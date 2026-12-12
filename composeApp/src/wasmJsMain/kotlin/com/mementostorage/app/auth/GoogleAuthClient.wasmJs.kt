@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.mementostorage.app.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mementostorage.app.drive.createHttpClient
import com.mementostorage.app.util.nowEpochMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.browser.localStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

// Works with the drive.file scope alone, so no extra "email" permission has to be requested.
private const val DRIVE_ABOUT_ENDPOINT = "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)"

private const val KEY_ACCESS_TOKEN = "memento_storage.google.access_token"
private const val KEY_EXPIRES_AT = "memento_storage.google.expires_at"
private const val KEY_EMAIL = "memento_storage.google.email"

// Left behind by the earlier redirect-based sign-in; cleared on startup.
private val LEGACY_KEYS = listOf("memento_storage.google.refresh_token", "memento_storage.google.pkce_verifier")

private val lenientJson = Json { ignoreUnknownKeys = true }

/**
 * Asks Google Identity Services (loaded by index.html) for an access token. It opens Google's
 * popup, which closes by itself when the user has already granted access, so it must be called
 * from a click. Exactly one of [onToken] / [onError] is called.
 */
private fun jsRequestAccessToken(
    clientId: String,
    scope: String,
    loginHint: String,
    onToken: (accessToken: String, expiresInSeconds: Int) -> Unit,
    onError: (message: String) -> Unit,
): Unit = js(
    """{
    const oauth2 = window.google && window.google.accounts && window.google.accounts.oauth2;
    if (!oauth2) {
        onError('Google のログイン部品を読み込めませんでした。ページを再読み込みしてください');
        return;
    }
    const config = {
        client_id: clientId,
        scope: scope,
        callback: (response) => {
            if (response.error) onError(response.error_description || response.error);
            else onToken(response.access_token, Number(response.expires_in) || 3600);
        },
        error_callback: (error) => onError(error.type === 'popup_closed' ? 'ログインがキャンセルされました' : (error.message || error.type || 'unknown')),
    };
    if (loginHint) config.login_hint = loginHint;
    oauth2.initTokenClient(config).requestAccessToken();
}""",
)

/**
 * Signs in with Google Identity Services' token flow, which needs only the OAuth client ID —
 * no client secret ends up in the published page. Browser-only apps get no refresh token, so
 * the access token lasts about an hour; when it runs out the state flips to
 * [GoogleAuthState.sessionExpired] and the user reconnects with one click.
 */
class WasmJsGoogleAuthClient(private val httpClient: HttpClient) : GoogleAuthClient {
    private val _authState = MutableStateFlow(loadPersistedState())
    override val authState: StateFlow<GoogleAuthState> = _authState

    override suspend fun signIn(): Result<Unit> {
        _authState.value = _authState.value.copy(authError = null)
        val result = requestToken()
            .mapCatching { (accessToken, expiresInSeconds) ->
                localStorage.setItem(KEY_ACCESS_TOKEN, accessToken)
                localStorage.setItem(KEY_EXPIRES_AT, (nowEpochMillis() + expiresInSeconds * 1000L).toString())
                runCatching { fetchAccountEmail(accessToken) }.getOrNull()?.let { localStorage.setItem(KEY_EMAIL, it) }
                _authState.value = GoogleAuthState(isSignedIn = true, accountEmail = localStorage.getItem(KEY_EMAIL))
            }
        result.exceptionOrNull()?.let { error ->
            _authState.value = _authState.value.copy(authError = "ログインに失敗しました: ${error.message}")
        }
        return result
    }

    override suspend fun signOut() {
        localStorage.removeItem(KEY_ACCESS_TOKEN)
        localStorage.removeItem(KEY_EXPIRES_AT)
        localStorage.removeItem(KEY_EMAIL)
        _authState.value = GoogleAuthState()
    }

    override suspend fun getAccessToken(): String? {
        val token = localStorage.getItem(KEY_ACCESS_TOKEN) ?: return null
        val expiresAt = localStorage.getItem(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (nowEpochMillis() < expiresAt - 60_000) return token

        localStorage.removeItem(KEY_ACCESS_TOKEN)
        localStorage.removeItem(KEY_EXPIRES_AT)
        _authState.value = expiredState()
        return null
    }

    private suspend fun requestToken(): Result<Pair<String, Int>> = suspendCancellableCoroutine { continuation ->
        jsRequestAccessToken(
            clientId = GoogleOAuthConfig.webClientId,
            scope = DRIVE_FILE_SCOPE,
            loginHint = localStorage.getItem(KEY_EMAIL).orEmpty(),
            onToken = { token, expiresIn ->
                if (continuation.isActive) continuation.resume(Result.success(token to expiresIn))
            },
            onError = { message ->
                if (continuation.isActive) continuation.resume(Result.failure(IllegalStateException(message)))
            },
        )
    }

    private suspend fun fetchAccountEmail(accessToken: String): String? {
        val response = httpClient.get(DRIVE_ABOUT_ENDPOINT) {
            header("Authorization", "Bearer $accessToken")
        }
        return lenientJson.decodeFromString(AboutResponse.serializer(), response.bodyAsText()).user?.emailAddress
    }

    private fun expiredState() = GoogleAuthState(
        isSignedIn = false,
        accountEmail = localStorage.getItem(KEY_EMAIL),
        sessionExpired = true,
    )

    private fun loadPersistedState(): GoogleAuthState {
        LEGACY_KEYS.forEach { localStorage.removeItem(it) }
        val email = localStorage.getItem(KEY_EMAIL)
        val hasToken = localStorage.getItem(KEY_ACCESS_TOKEN) != null
        val expiresAt = localStorage.getItem(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        return when {
            hasToken && nowEpochMillis() < expiresAt - 60_000 -> GoogleAuthState(isSignedIn = true, accountEmail = email)
            hasToken || email != null -> expiredState()
            else -> GoogleAuthState()
        }
    }
}

@Serializable
private data class AboutResponse(val user: AboutUser? = null)

@Serializable
private data class AboutUser(val emailAddress: String? = null)

@Composable
actual fun rememberGoogleAuthClient(): GoogleAuthClient = remember { WasmJsGoogleAuthClient(createHttpClient()) }
