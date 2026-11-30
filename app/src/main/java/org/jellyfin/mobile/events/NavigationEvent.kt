package org.jellyfin.mobile.events

/**
 * 需要导航到具体 Compose 路由的事件，由根 NavHost collect。
 */
sealed interface NavigationEvent {
    data object OpenSettings : NavigationEvent
    data object OpenDownloads : NavigationEvent
    data object LaunchPlayer : NavigationEvent

    /**
     * webapp 已经退无可退（在它自己的首页上按了返回）。
     *
     * 只在「原生浏览 + 兼容模式」下发出：这时网页是从原生界面进去的一个页面，
     * 退到底意味着"关掉网页回原生"，不是退出应用。
     */
    data object CloseWeb : NavigationEvent
}
