package org.jellyfin.mobile.ui.screens.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import timber.log.Timber
import java.util.UUID

data class LoginUiState(
    val username: String = "",
    val password: String = "",
    val loading: Boolean = false,
    val error: LoginError? = null,
) {
    val canSubmit: Boolean get() = username.isNotBlank() && password.isNotEmpty() && !loading
}

enum class LoginError { CREDENTIALS, NETWORK, GENERIC }

sealed interface LoginEvent {
    data class Success(val userId: UUID, val accessToken: String) : LoginEvent
}

/**
 * 原生登录。
 *
 * 之前登录是网页的事：WebView 载入首页，用户在那里输账号，原生再从
 * `localStorage['jellyfin_credentials']` 把 token 抓出来（JellyfinWebViewClient）。
 * 原生界面要独立可用，这一步必须自己做 —— 否则去掉 WebView 就没人能登录。
 */
class LoginViewModel : ViewModel(), KoinComponent {
    private val apiClient: ApiClient = get()

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private val _events = Channel<LoginEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun onUsernameChange(value: String) {
        _state.update { it.copy(username = value, error = null) }
    }

    fun onPasswordChange(value: String) {
        _state.update { it.copy(password = value, error = null) }
    }

    fun submit() {
        val current = _state.value
        if (!current.canSubmit) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                // 单例 ApiClient 上可能还挂着上一个账号的 token。先清掉再登录，
                // 保证返回的 token 一定属于这次输入的用户，而不是被服务端复用旧会话。
                apiClient.update(accessToken = null)
                val result = apiClient.userApi.authenticateUserByName(
                    AuthenticateUserByName(
                        username = current.username.trim(),
                        pw = current.password,
                    ),
                ).content
                val user = result.user
                val token = result.accessToken
                if (user == null || token == null) {
                    _state.update { it.copy(loading = false, error = LoginError.GENERIC) }
                    return@launch
                }
                _state.update { it.copy(loading = false) }
                _events.send(LoginEvent.Success(user.id, token))
            } catch (e: InvalidStatusException) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = if (e.status == 401 || e.status == 403) LoginError.CREDENTIALS else LoginError.GENERIC,
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Native sign-in failed")
                _state.update { it.copy(loading = false, error = LoginError.NETWORK) }
            }
        }
    }
}
