package org.jellyfin.mobile.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.data.dao.ServerDao
import org.jellyfin.mobile.data.dao.UserDao
import org.jellyfin.mobile.data.entity.ServerEntity
import org.jellyfin.mobile.data.entity.ServerUser
import org.jellyfin.mobile.data.entity.UserEntity
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.DeviceInfo
import timber.log.Timber
import java.util.UUID

/**
 * 本地会话的唯一写入点。
 *
 * 会话由三部分组成：Room 里的 server / user 行、AppPreferences 里的两个指针、
 * 以及单例 [ApiClient] 上实际生效的 baseUrl + accessToken。三者必须一起改——
 * 只改一部分，就会出现「界面认为已登录、请求却没有令牌」这类看起来自相矛盾的现象。
 * 所以这里所有公开方法都以"应用一整套状态"收尾，而不是各自 update 一个字段。
 */
class ApiClientController(
    private val appPreferences: AppPreferences,
    private val jellyfin: Jellyfin,
    private val apiClient: ApiClient,
    private val serverDao: ServerDao,
    private val userDao: UserDao,
) {
    private val baseDeviceInfo: DeviceInfo
        get() = jellyfin.options.deviceInfo!!

    /**
     * 切到 [hostname] 指向的服务器，并把本地已有的登录态一并应用到 [apiClient]。
     *
     * 换了服务器就必须把用户指针一起清掉：user 表按 (server_id, user_id) 划分，
     * 上一台服务器的 userId 和 token 在新服务器上既不存在也不通用。留着它会让
     * 调用方以为"已登录"，而新服务器上每个请求都是 401 —— 用户看到的就是一个
     * 什么内容都没有的首页。
     *
     * 连回同一台服务器（hostname 相同）时保留登录态：那是在重连，记住登录正是它的价值。
     * 但保留不等于信任 —— 调用方拿到返回值后仍要用 [verifySession] 确认一次。
     */
    suspend fun connect(hostname: String): ServerEntity {
        val previousServerId = appPreferences.currentServerId
        val server = withContext(Dispatchers.IO) {
            serverDao.getServerByHostname(hostname)?.let { return@withContext it }
            val id = serverDao.insert(hostname)
            serverDao.getServer(id) ?: error("server row $id is missing right after insert")
        }

        appPreferences.currentServerId = server.id
        if (previousServerId != null && previousServerId != server.id) {
            appPreferences.currentUserId = null
        }

        applySession(server, loadSavedUser())
        return server
    }

    /**
     * 冷启动恢复：读出上次的服务器与登录态，应用到 [apiClient]。
     *
     * 返回 null 表示连服务器都没选过。返回的 user 为 null 表示有服务器但没有可用登录态
     * （从未登录，或 token 已被抹掉）——这两种情况都要走登录页，不能进首页。
     */
    suspend fun restoreSavedSession(): SavedSession? {
        val server = loadSavedServer() ?: return null
        val user = loadSavedUser()
        if (user == null) appPreferences.currentUserId = null
        applySession(server, user)
        return SavedSession(server, user)
    }

    /**
     * 向服务器确认 [user] 的令牌还有效。
     *
     * 只有服务器明确拒绝（401/403）才判定失效：网络不通、服务器在重启这类问题
     * 不能让用户被登出——那会把"地铁里打开应用"变成"每次都要重新输密码"。
     */
    @Suppress("TooGenericExceptionCaught") // 这里的"任何异常"都只表示"没能确认"，不是错误处理
    suspend fun verifySession(user: UserEntity): SessionVerification = withContext(Dispatchers.IO) {
        try {
            val current = apiClient.userApi.getCurrentUser().content
            if (current.id == user.userId) {
                SessionVerification.Valid
            } else {
                // 令牌能用，但属于另一个账号：本地这条记录已经不能代表"当前用户"。
                Timber.w("Saved user %s does not match token owner %s", user.userId, current.id)
                SessionVerification.Unauthorized
            }
        } catch (e: InvalidStatusException) {
            if (e.status == HTTP_UNAUTHORIZED || e.status == HTTP_FORBIDDEN) {
                SessionVerification.Unauthorized
            } else {
                SessionVerification.Unreachable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Session verification failed, keeping local session")
            SessionVerification.Unreachable
        }
    }

    suspend fun setupUser(serverId: Long, userId: UUID, accessToken: String) {
        appPreferences.currentUserId = withContext(Dispatchers.IO) {
            userDao.upsert(serverId, userId, accessToken)
        }
        configureApiClientUser(userId, accessToken)
    }

    suspend fun loadSavedServer(): ServerEntity? {
        val server = withContext(Dispatchers.IO) {
            val serverId = appPreferences.currentServerId ?: return@withContext null
            serverDao.getServer(serverId)
        }
        configureApiClientServer(server)
        return server
    }

    /**
     * 当前登录用户（只代表"本地有记录且带令牌"，不代表令牌有效）。
     *
     * user 表按 (server_id, user_id) 划分，所以除了 userId 还要校验它属于当前 server ——
     * 只按主键查会把"另一台服务器的用户"当成已登录。
     */
    /**
     * 当前登录用户（只代表"本地有记录且带令牌"，不代表令牌有效）。
     *
     * user 表按 (server_id, user_id) 划分，所以除了 userId 还要校验它属于当前 server ——
     * 只按主键查会把"另一台服务器的用户"当成已登录。
     */
    suspend fun loadSavedUser(): UserEntity? = withContext(Dispatchers.IO) {
        val serverId = appPreferences.currentServerId ?: return@withContext null
        val userId = appPreferences.currentUserId ?: return@withContext null
        userDao.getUser(userId)
            ?.takeIf { user -> user.serverId == serverId && user.accessToken != null }
    }

    suspend fun loadSavedServerUser(): ServerUser? {
        val serverUser = withContext(Dispatchers.IO) {
            val serverId = appPreferences.currentServerId ?: return@withContext null
            val userId = appPreferences.currentUserId ?: return@withContext null
            userDao.getServerUser(serverId, userId)
        }

        configureApiClientServer(serverUser?.server)

        if (serverUser?.user?.accessToken != null) {
            configureApiClientUser(serverUser.user.userId, serverUser.user.accessToken)
        } else {
            resetApiClientUser()
        }

        return serverUser
    }

    /**
     * 丢弃当前登录态，保留"连的是哪台服务器"。
     *
     * 令牌被拒绝、用户主动退出，走的是同一条路：本地这一行留着（下次登录会复用
     * 同一个 userId），但 access_token 抹掉、指针清空，[apiClient] 立刻失去身份。
     * 只动本地、不调服务端注销 —— SDK 1.8 的 SessionApi 没有 logout 端点；本地 token
     * 一清，这个客户端就再也取不到任何数据，等价于网页端退出登录。
     * 服务器记录与当前选中的服务器都保留：退出登录不该顺带把"连接哪台服务器"也忘掉。
     */
    suspend fun clearSession() {
        withContext(Dispatchers.IO) {
            appPreferences.currentUserId?.let { userDao.logout(it) }
            appPreferences.currentUserId = null
        }
        resetApiClientUser()
    }

    suspend fun loadPreviouslyUsedServers(): List<ServerEntity> = withContext(Dispatchers.IO) {
        serverDao.getAllServers().filterNot { server ->
            server.id == appPreferences.currentServerId
        }
    }

    /** 把「服务器 + 用户」这一整套写进 [apiClient]：baseUrl 与令牌必须同时到位。 */
    private fun applySession(server: ServerEntity, user: UserEntity?) {
        apiClient.update(baseUrl = server.hostname)
        val token = user?.accessToken
        if (user != null && token != null) {
            configureApiClientUser(user.userId, token)
        } else {
            resetApiClientUser()
        }
    }

    private fun configureApiClientServer(server: ServerEntity?) {
        apiClient.update(baseUrl = server?.hostname)
    }

    private fun configureApiClientUser(userId: UUID, accessToken: String) {
        apiClient.update(
            accessToken = accessToken,
            // Append user id to device id to ensure uniqueness across sessions
            deviceInfo = baseDeviceInfo.copy(id = baseDeviceInfo.id + userId),
        )
    }

    private fun resetApiClientUser() {
        apiClient.update(
            accessToken = null,
            deviceInfo = baseDeviceInfo,
        )
    }

    fun getApiClient(server: Long, user: Long): ApiClient {
        val serverUser = userDao.getServerUser(server, user) ?: error("Invalid server user combination (server=$server, user=$user)")

        return jellyfin.createApi(
            baseUrl = serverUser.server.hostname,
            accessToken = serverUser.user.accessToken,
            deviceInfo = baseDeviceInfo.copy(id = baseDeviceInfo.id + serverUser.user.userId),
        )
    }

    private companion object {
        /** 令牌无效 / 无权访问：这两种状态都表示"这张票不能再用了"。 */
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
    }
}

/** 冷启动时从本地恢复出来的会话：服务器一定有，登录态可能没有。 */
data class SavedSession(
    val server: ServerEntity,
    val user: UserEntity?,
)

/** 登录态校验结果。 */
enum class SessionVerification {
    /** 令牌有效。 */
    Valid,

    /** 服务器明确拒绝：令牌失效或不属于当前账号。 */
    Unauthorized,

    /** 没能问到服务器（离线、超时、5xx）：不能据此登出。 */
    Unreachable,
}
