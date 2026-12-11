package com.jamarr.tv.presentation

import android.os.Build
import android.security.NetworkSecurityPolicy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamarr.android.data.DevicePoll
import com.jamarr.android.data.JamarrApiException
import com.jamarr.tv.TvContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SignInUi {
    /** Type the server's address. */
    data class Server(val url: String, val error: String? = null, val busy: Boolean = false) : SignInUi
    /** Show the code: approve it on [activateUrl] (the QR code links [qrUrl], with the code filled in). */
    data class Code(
        val server: String,
        val userCode: String,
        val activateUrl: String,
        val qrUrl: String,
        val expiresAtMs: Long,
        val denied: Boolean = false,
    ) : SignInUi
    /** Username and password, typed with the remote. [codeless]: the server has no sign-in by code (older Jamarr). */
    data class Password(
        val server: String,
        val error: String? = null,
        val busy: Boolean = false,
        val codeless: Boolean = false,
    ) : SignInUi
}

/**
 * Sign-in: the server address, then a device code the user approves on /activate from a phone or computer
 * (the TV polls until then); a password form as the fallback. A code that expires is replaced by a new one.
 */
class SignInViewModel(private val c: TvContainer) : ViewModel() {
    private val mutable = MutableStateFlow<SignInUi>(SignInUi.Server(""))
    val state: StateFlow<SignInUi> = mutable.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            val saved = c.settings.current().serverUrl
            if (saved.isNotBlank()) startCode(saved) else mutable.value = SignInUi.Server("https://")
        }
    }

    fun connect(url: String) {
        val server = runCatching { c.api.normalizeServerUrl(url) }.getOrElse {
            mutable.value = SignInUi.Server(url, "Start the address with http:// or https://")
            return
        }
        // Release builds talk HTTPS only: say so, rather than "no server answered" when Android blocks plain HTTP.
        val host = runCatching { java.net.URI(server).host }.getOrNull()
        if (server.startsWith("http://") && host != null && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)) {
            mutable.value = SignInUi.Server(server, "This app only connects over HTTPS. Use your server's https:// address.")
            return
        }
        mutable.value = SignInUi.Server(server, busy = true)
        viewModelScope.launch {
            if (!c.api.isServerReachable(server)) {
                mutable.value = SignInUi.Server(server, "No Jamarr server answered at $server.")
                return@launch
            }
            c.setServer(server)
            startCode(server)
        }
    }

    fun changeServer() {
        job?.cancel()
        if (mutable.value is SignInUi.Password && (mutable.value as SignInUi.Password).busy) return
        val current = (mutable.value as? SignInUi.Code)?.server ?: (mutable.value as? SignInUi.Password)?.server ?: "https://"
        mutable.value = SignInUi.Server(current)
    }

    fun usePassword() {
        job?.cancel()
        val server = (mutable.value as? SignInUi.Code)?.server ?: return
        mutable.value = SignInUi.Password(server)
    }

    fun useCode() {
        val server = (mutable.value as? SignInUi.Password)?.server ?: return
        startCode(server)
    }

    fun signInWithPassword(username: String, password: String) {
        val s = mutable.value as? SignInUi.Password ?: return
        mutable.value = s.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val login = c.api.login(s.server, username.trim(), password)
                c.onSignedIn(s.server, login.accessToken, username.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = s.copy(busy = false, error = e.userMessage())
            }
        }
    }

    private fun startCode(server: String) {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                val started = try {
                    c.api.startDeviceSignIn(server, "Jamarr TV · ${Build.MODEL}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: JamarrApiException) {
                    // A server from before sign-in by code: the password form is the only way in.
                    if (e.statusCode == 404 || e.statusCode == 405) {
                        mutable.value = SignInUi.Password(server, codeless = true)
                    } else {
                        mutable.value = SignInUi.Server(server, e.userMessage())
                    }
                    return@launch
                } catch (e: Exception) {
                    mutable.value = SignInUi.Server(server, e.userMessage())
                    return@launch
                }
                val compact = started.userCode.replace("-", "")
                val code = SignInUi.Code(
                    server = server,
                    userCode = started.userCode,
                    activateUrl = server + started.verificationPath,
                    qrUrl = "$server${started.verificationPath}?c=$compact",
                    expiresAtMs = System.currentTimeMillis() + started.expiresIn * 1000L,
                )
                mutable.value = code
                var interval = started.interval.coerceAtLeast(2) * 1000L
                poll@ while (System.currentTimeMillis() < code.expiresAtMs) {
                    delay(interval)
                    val result = try {
                        c.api.pollDeviceSignIn(server, started.deviceCode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        continue@poll // a dropped poll on a flaky network; the code is still good
                    }
                    when (result) {
                        is DevicePoll.Approved -> {
                            c.onSignedIn(server, result.accessToken, result.displayName ?: result.username.orEmpty())
                            return@launch
                        }
                        DevicePoll.Pending -> Unit
                        DevicePoll.SlowDown -> interval += 5_000L
                        DevicePoll.Denied -> {
                            mutable.value = code.copy(denied = true)
                            delay(4_000L)
                            break@poll
                        }
                        DevicePoll.Expired -> break@poll
                    }
                }
                // Expired or denied: a fresh code.
            }
        }
    }
}
