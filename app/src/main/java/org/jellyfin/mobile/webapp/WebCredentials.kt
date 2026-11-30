package org.jellyfin.mobile.webapp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jellyfin.mobile.data.entity.ServerEntity
import org.jellyfin.mobile.data.entity.UserEntity
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.systemApi
import timber.log.Timber

/**
 * 把原生登录态移交给 jellyfin-web。
 *
 * 网页宿主是另一套身份体系：它的登录状态只存在 `localStorage['jellyfin_credentials']`，
 * 原生登录写的是 Room。两边互不相通，于是从「我的 → 兼容模式」进来时，用户会看到一个
 * 又要输密码的登录页 —— 而同一份 token 就在内存里。这里把 Room 里的会话拼成
 * jellyfin-web 认得的结构，由宿主在页面加载时写进 localStorage。
 *
 * 字段是照着 web 端的凭证结构对齐的，两处不做会出问题：
 * - `LastConnectionMode = 2`（Manual）+ `ManualAddress`：让网页直接用我们给的地址。
 *   缺了它网页会走 Local/Remote 探测，多打几轮 `/System/Info/Public`，而且常常把
 *   局域网地址判成外网。
 * - `Id` / `Name`：web 用 `Id` 当服务器主键，没有就会在地址簿里留下一条 undefined 记录。
 *
 * `Id` 只能从服务器拿（原生库表里只存了 hostname），所以要先 [prime] 一次。
 * 没 prime 过就返回 null，网页退回自己的登录流程 —— 也就是改造前的行为。
 */
class WebCredentialsProvider(private val apiClient: ApiClient) {

    private data class ServerIdentity(
        val hostname: String,
        val id: String,
        val name: String,
    )

    @Volatile
    private var identity: ServerIdentity? = null

    /**
     * 预取服务器身份（一次 `/System/Info/Public`）。
     *
     * 必须在主文档开始加载**之前**完成，否则网页已经按"没有凭证"渲染过一轮，
     * 只能靠重载补救（见 [JellyfinWebViewClient]），用户会看到登录页闪一下。
     */
    suspend fun prime(server: ServerEntity) {
        if (identity?.hostname == server.hostname) return
        val info = withContext(Dispatchers.IO) {
            runCatching { apiClient.systemApi.getPublicSystemInfo().content }
                .onFailure { Timber.w(it, "unable to read server identity for web credentials") }
                .getOrNull()
        } ?: return
        val serverId = info.id ?: return
        identity = ServerIdentity(
            hostname = server.hostname,
            id = serverId,
            name = info.serverName?.takeIf { it.isNotBlank() } ?: server.hostname,
        )
    }

    /**
     * 生成写凭证的 JS。调用方在 WebView 线程上直接调用，因此这里不能有挂起。
     *
     * @return null 表示这次不接管（没 prime 过，或用户没有 token），网页自己登录。
     */
    fun toLocalStorageScript(server: ServerEntity, user: UserEntity): String? {
        val token = user.accessToken ?: return null
        val serverIdentity = identity?.takeIf { it.hostname == server.hostname } ?: return null

        val credentials = buildJsonObject {
            putJsonArray("Servers") {
                addJsonObject {
                    put("Id", serverIdentity.id)
                    put("Name", serverIdentity.name)
                    put("ManualAddress", server.hostname.trimEnd('/'))
                    put("LastConnectionMode", MANUAL_CONNECTION_MODE)
                    put("AccessToken", token)
                    put("UserId", user.userId.toString())
                    put("DateLastAccessed", System.currentTimeMillis())
                    put("IsLocalNetwork", true)
                }
            }
        }.toString()

        return """
            (function() {
              try {
                window.localStorage.setItem('jellyfin_credentials', JSON.stringify($credentials));
                return 'seeded';
              } catch (e) {
                return 'error';
              }
            })()
        """.trimIndent()
    }

    companion object {
        /** jellyfin-web 的 `ConnectionMode.Manual`。Local=0、Remote=1、Manual=2。 */
        private const val MANUAL_CONNECTION_MODE = 2

        /**
         * 校验网页是否真的拿到了会话。返回 'ok' / 'missing'（被 evaluateJavascript
         * 包成 JSON 字符串，调用方负责去掉引号）。
         */
        const val CREDENTIALS_CHECK_JS = """
            (function() {
              try {
                var raw = window.localStorage.getItem('jellyfin_credentials');
                if (!raw) return 'missing';
                var creds = JSON.parse(raw);
                var server = (creds.Servers || [])[0];
                if (!server || !server.AccessToken || !server.UserId) return 'missing';
                return 'ok';
              } catch (e) {
                return 'missing';
              }
            })()
        """
    }
}
