package org.jellyfin.mobile.app

import org.jellyfin.mobile.data.entity.ServerEntity
import org.jellyfin.mobile.data.entity.UserEntity

/**
 * 应用会话：一台服务器，以及它上面（可能存在的）登录态。
 *
 * 为什么把服务器和用户合成一个状态，而不是两个独立的流：
 * 导航只需要回答一个问题 ——「现在能进首页吗」。分成两个流时，中间必然出现
 * 「服务器已切换、用户还是上一台的」这种组合，任何一次重组读到它都会导航错。
 * 合成之后，每一个状态本身就是一个自洽的完整事实。
 *
 * 另一个关键点：这里的状态代表**已经验证过**的登录态，不只是"本地库里有一行 token"。
 * 本地 token 可能早已失效（服务器重装、被远程登出、密码被改），拿着它进首页，
 * 用户看到的就是一个什么都加载不出来的空页面 —— 而且没有任何回到登录页的入口。
 */
sealed interface SessionState {
    /**
     * 正在恢复/校验会话（冷启动、切换服务器、重新登录）。导航层此时不动作：
     * 还没确认完就跳转，会出现"先闪一下首页再退回登录页"。
     */
    data object Loading : SessionState

    /** 没有选择服务器（首次启动、从网页退回选服页）。 */
    data object NeedsServer : SessionState

    /**
     * 有服务器，但没有可用登录态。
     *
     * [reason] 决定登录页要说什么：是普通登录，还是"登录已失效"。
     */
    data class NeedsLogin(
        val server: ServerEntity,
        val reason: LoginReason = LoginReason.NONE,
    ) : SessionState

    /** 已登录，且令牌刚被服务器确认过（或服务器暂时不可达、沿用本地登录态）。 */
    data class SignedIn(
        val server: ServerEntity,
        val user: UserEntity,
    ) : SessionState

    enum class LoginReason {
        /** 首次登录、或主动退出。 */
        NONE,

        /** 令牌被服务器拒绝（401/403）：过期的会话，需要重新输密码。 */
        EXPIRED,

        /** 用户主动退出登录。 */
        SIGNED_OUT,
    }
}

/** 当前状态对应的服务器；没有服务器时为 null。 */
val SessionState.server: ServerEntity?
    get() = when (this) {
        is SessionState.NeedsLogin -> server
        is SessionState.SignedIn -> server
        SessionState.Loading, SessionState.NeedsServer -> null
    }

/** 当前状态对应的登录用户；未登录时为 null。 */
val SessionState.user: UserEntity?
    get() = (this as? SessionState.SignedIn)?.user
