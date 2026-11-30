package org.jellyfin.mobile.ui.screens.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import timber.log.Timber
import java.util.UUID

data class ProfileUser(
    val id: UUID,
    val name: String,
    val imageTag: String?,
)

/**
 * 「我的」页的用户资料。
 *
 * 登录成功后本地只存了 userId 与 token（UserEntity），用户名与头像 tag 都在服务端，
 * 所以进页面要补一次 `/Users/Me`。昵称/头像并非关键路径：请求失败时退回占位文案，
 * 页面其余入口照常可用 —— 不为了让头像显示出来而把整页卡在 loading 上。
 */
class ProfileViewModel : ViewModel(), KoinComponent {
    private val apiClient: ApiClient = get()

    private val _user = MutableStateFlow<ProfileUser?>(null)
    val user: StateFlow<ProfileUser?> = _user.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val me = apiClient.userApi.getCurrentUser().content
                _user.value = ProfileUser(
                    id = me.id,
                    name = me.name.orEmpty().ifBlank { me.serverName.orEmpty() },
                    imageTag = me.primaryImageTag,
                )
            } catch (e: Exception) {
                Timber.w(e, "unable to read current user for profile screen")
            }
        }
    }
}
