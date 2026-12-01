package org.jellyfin.mobile

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.app.SavedSession
import org.jellyfin.mobile.app.SessionState
import org.jellyfin.mobile.app.SessionVerification
import org.jellyfin.mobile.app.server
import org.jellyfin.mobile.app.user
import timber.log.Timber
import java.util.UUID

/**
 * 应用级会话。
 *
 * 只对外暴露一个 [SessionState]：导航层据此决定去选服页、登录页还是首页。
 * 所有会改动会话的动作（恢复、切换服务器、登录、登出、失效）都串行执行——
 * 它们都会同时改 Room、DataStore 与 ApiClient 三处，并发进入必然把三处写乱。
 */
class MainViewModel(
    app: Application,
    private val apiClientController: ApiClientController,
) : AndroidViewModel(app) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** 会话读写的串行锁，见类注释。 */
    private val sessionMutex = Mutex()

    /** 上次向服务器确认令牌的时间，用于节流前台校验。 */
    private var lastVerifiedAt = 0L

    init {
        viewModelScope.launch {
            // 先把 ApiClient 的 baseUrl/token 从数据库里恢复出来。旧流程里这一步是
            // WebView 登录后由 setupUser 顺带完成的；原生界面不等 WebView，必须自己恢复，
            // 否则冷启动后第一个请求就是 401。
            sessionMutex.withLock { restoreSession() }
        }
    }

    @Suppress("TooGenericExceptionCaught") // 恢复失败（数据库损坏等）不该让应用起不来
    private suspend fun restoreSession() {
        val saved = try {
            apiClientController.restoreSavedSession()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Failed to restore the saved session")
            null
        }
        if (saved == null) {
            _state.value = SessionState.NeedsServer
            return
        }
        if (saved.user == null) {
            _state.value = SessionState.NeedsLogin(saved.server)
            return
        }
        verifyBeforeEntering(saved, SessionState.LoginReason.EXPIRED)
    }

    /**
     * 确认 [saved] 的令牌仍然有效，然后落到具体状态。
     *
     * 这里是"空首页"的根治点：本地有一条带 token 的记录并不等于登录态可用。
     * 服务器重装、令牌被远程吊销、改过密码，都会让本地 token 变成一张废票，
     * 而带着它进首页的后果是每个请求 401 —— 页面上一片空白，且没有回到登录页的入口。
     */
    private suspend fun verifyBeforeEntering(saved: SavedSession, reasonIfInvalid: SessionState.LoginReason) {
        val user = saved.user ?: return
        // 校验期间停在 Loading：此时任何入口都不该出现，否则会先闪一下首页再退回登录页。
        _state.value = SessionState.Loading
        // 但也不能一直被它挡住：服务器不可达时这个请求要等到超时，用户会对着一个
        // 永远不动的选服页。超时按"确认不了"处理（保留登录态先放行），首页自己的
        // 请求很快会给出真正的错误，并且能就地重试。
        val result = withTimeoutOrNull(VERIFY_TIMEOUT_MS) {
            apiClientController.verifySession(user)
        } ?: SessionVerification.Unreachable
        when (result) {
            SessionVerification.Valid -> {
                lastVerifiedAt = SystemClock.elapsedRealtime()
                _state.value = SessionState.SignedIn(saved.server, user)
            }

            SessionVerification.Unauthorized -> {
                Timber.i("Saved session rejected by server, returning to sign-in")
                apiClientController.clearSession()
                _state.value = SessionState.NeedsLogin(saved.server, reasonIfInvalid)
            }

            // 离线/服务器暂时不可达：保留本地登录态。把用户登出会让"地铁里打开应用"
            // 变成"每次都要重新输密码"，而下载、离线播放本来就不需要网络。
            SessionVerification.Unreachable -> _state.value = SessionState.SignedIn(saved.server, user)
        }
    }

    /**
     * 连接 [hostname] 这台服务器。
     *
     * 连回一台用过的服务器时会沿用本地登录态，但必须确认它还有效——否则就是
     * "输完地址直接进了一个空首页、连账号密码页都没机会看到"。
     */
    suspend fun switchServer(hostname: String) = sessionMutex.withLock {
        _state.value = SessionState.Loading
        val server = apiClientController.connect(hostname)
        val saved = SavedSession(server, apiClientController.loadSavedUser())
        if (saved.user == null) {
            _state.value = SessionState.NeedsLogin(server)
        } else {
            verifyBeforeEntering(saved, SessionState.LoginReason.EXPIRED)
        }
    }

    suspend fun setupUser(serverId: Long, userId: UUID, accessToken: String) = sessionMutex.withLock {
        apiClientController.setupUser(serverId, userId, accessToken)
        val server = apiClientController.loadSavedServer()
        val user = apiClientController.loadSavedUser()
        if (server == null || user == null) {
            Timber.w("Signed in but the session could not be read back")
            _state.value = server?.let { SessionState.NeedsLogin(it) } ?: SessionState.NeedsServer
        } else {
            lastVerifiedAt = SystemClock.elapsedRealtime()
            _state.value = SessionState.SignedIn(server, user)
        }
    }

    /**
     * 退出登录。状态落到 [SessionState.NeedsLogin]，导航层据此回到登录页 ——
     * 退出动作本身不碰导航，避免"谁负责跳转"散落在两个地方。
     */
    fun logout() {
        viewModelScope.launch {
            sessionMutex.withLock {
                val server = apiClientController.loadSavedServer()
                apiClientController.clearSession()
                _state.value = server
                    ?.let { SessionState.NeedsLogin(it, SessionState.LoginReason.SIGNED_OUT) }
                    ?: SessionState.NeedsServer
            }
        }
    }

    /**
     * 使用过程中收到 401：登录态已经失效，立刻退回登录页。
     *
     * 与 [logout] 的区别只在文案（"登录已失效"而不是"已退出"），动作完全一样。
     */
    fun onSessionExpired() {
        viewModelScope.launch {
            sessionMutex.withLock {
                if (_state.value !is SessionState.SignedIn) return@withLock
                val server = apiClientController.loadSavedServer()
                apiClientController.clearSession()
                _state.value = server
                    ?.let { SessionState.NeedsLogin(it, SessionState.LoginReason.EXPIRED) }
                    ?: SessionState.NeedsServer
            }
        }
    }

    /**
     * 回到前台时静默确认一次登录态（节流）。
     *
     * 令牌可能在应用退到后台期间被吊销（在网页端点了"登出所有设备"、管理员删了用户）。
     * 不确认的话，回来点开任何页面都是一片空白，用户只能靠重启应用碰运气。
     */
    fun revalidateSession() {
        val current = _state.value as? SessionState.SignedIn ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVerifiedAt < REVALIDATE_INTERVAL_MS) return
        lastVerifiedAt = now
        viewModelScope.launch {
            sessionMutex.withLock {
                val state = _state.value as? SessionState.SignedIn ?: return@withLock
                if (apiClientController.verifySession(state.user) == SessionVerification.Unauthorized) {
                    Timber.i("Session expired while in background")
                    apiClientController.clearSession()
                    _state.value = SessionState.NeedsLogin(state.server, SessionState.LoginReason.EXPIRED)
                }
            }
        }
    }

    /**
     * Temporarily unset the selected server to be able to connect to a different one
     */
    fun resetServer() {
        _state.value = SessionState.NeedsServer
    }

    private companion object {
        /** 前台校验节流：切回来一次就发一次确认请求没有必要。 */
        const val REVALIDATE_INTERVAL_MS = 60_000L

        /** 冷启动/切换服务器时确认令牌的上限，超时按"确认不了"处理，见 [verifyBeforeEntering]。 */
        const val VERIFY_TIMEOUT_MS = 4_000L
    }
}
