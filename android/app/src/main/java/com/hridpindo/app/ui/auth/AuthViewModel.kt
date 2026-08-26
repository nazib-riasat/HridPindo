package com.hridpindo.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hridpindo.app.data.Supa
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class AuthUiState(
    val email: String = "",
    val password: String = "",
    val fullName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    /** True while we're waiting for the 6-digit email-confirmation code. */
    val awaitingOtp: Boolean = false,
    val otp: String = "",
)

/**
 * Email/password + Google auth against the same Supabase backend as the web app.
 * The session is observed app-wide via [Supa.client.auth.sessionStatus] (see AppRoot),
 * so a successful sign-in navigates automatically. Google uses the browser-redirect
 * OAuth flow (scheme/host configured in [Supa]); MainActivity.handleDeeplinks completes it.
 */
class AuthViewModel : ViewModel() {
    private val _ui = MutableStateFlow(AuthUiState())
    val ui: StateFlow<AuthUiState> = _ui.asStateFlow()

    fun onEmail(v: String) { _ui.value = _ui.value.copy(email = v, error = null) }
    fun onPassword(v: String) { _ui.value = _ui.value.copy(password = v, error = null) }
    fun onFullName(v: String) { _ui.value = _ui.value.copy(fullName = v, error = null) }

    // Validation messages are passed in from the composable (which has the i18n
    // Strings via CompositionLocal — a ViewModel can't read Compose locals).
    fun signIn(msgMissing: String, msgNotConfirmed: String, msgRateLimited: String) {
        val s = _ui.value
        if (s.email.isBlank() || s.password.isBlank()) {
            _ui.value = s.copy(error = msgMissing); return
        }
        _ui.value = s.copy(loading = true, error = null, info = null)
        viewModelScope.launch {
            try {
                Supa.client.auth.signInWith(Email) {
                    email = s.email.trim()
                    password = s.password
                }
                _ui.value = _ui.value.copy(loading = false)
            } catch (e: Exception) {
                // The project has email confirmation ON, so an account created but
                // never verified fails here with "Email not confirmed". Don't dead-end
                // the user: mail them a fresh code and drop straight into the OTP step.
                if (isEmailNotConfirmed(e)) {
                    resendOtp(msgNotConfirmed, msgRateLimited, alsoEnterOtpStep = true)
                } else {
                    _ui.value = _ui.value.copy(loading = false, error = e.message ?: "Sign-in failed.")
                }
            }
        }
    }

    private fun isEmailNotConfirmed(e: Exception): Boolean {
        val m = (e.message ?: "").lowercase()
        return "email not confirmed" in m || "email_not_confirmed" in m || "not confirmed" in m
    }

    /**
     * Supabase's BUILT-IN SMTP allows only a couple of mails per hour per project
     * (it's a testing convenience, not a mail service — a real SMTP provider must be
     * configured before the pilot). Repeated signup/resend attempts hit it fast, and
     * the raw API text reads like a hard failure, so translate it: the account was
     * created, only the email was throttled.
     */
    private fun isEmailRateLimited(e: Exception): Boolean {
        val m = (e.message ?: "").lowercase()
        return "rate limit" in m || "over_email_send_rate_limit" in m || "too many requests" in m
    }

    private fun authError(e: Exception, fallback: String, rateLimitMsg: String): String =
        if (isEmailRateLimited(e)) rateLimitMsg else e.message ?: fallback

    fun signUp(msgFillAll: String, msgPwShort: String, msgCreated: String, msgRateLimited: String) {
        val s = _ui.value
        if (s.fullName.isBlank() || s.email.isBlank() || s.password.isBlank()) {
            _ui.value = s.copy(error = msgFillAll); return
        }
        if (s.password.length < 6) {
            _ui.value = s.copy(error = msgPwShort); return
        }
        _ui.value = s.copy(loading = true, error = null, info = null)
        viewModelScope.launch {
            try {
                Supa.client.auth.signUpWith(Email) {
                    email = s.email.trim()
                    password = s.password
                    data = buildJsonObject {
                        put("full_name", s.fullName.trim())
                        put("role", "patient")
                    }
                }
                // With email confirmation enabled (as this project is configured),
                // signUp returns NO session — Supabase emails a 6-digit code instead.
                // Mirror the web's two-step signup rather than pretending we're done.
                val session = Supa.client.auth.currentSessionOrNull()
                _ui.value = _ui.value.copy(
                    loading = false,
                    info = msgCreated,
                    awaitingOtp = session == null,
                    otp = "",
                )
            } catch (e: Exception) {
                // A throttled confirmation mail doesn't necessarily mean the account
                // failed to create, so still offer the code step — they can verify once
                // a code arrives, or resend after the cooldown.
                _ui.value = _ui.value.copy(
                    loading = false,
                    error = authError(e, "Sign-up failed.", msgRateLimited),
                    awaitingOtp = _ui.value.awaitingOtp || isEmailRateLimited(e),
                )
            }
        }
    }

    fun onOtp(v: String) {
        _ui.value = _ui.value.copy(otp = v.filter { it.isDigit() }.take(6), error = null)
    }

    /** Leave the code step and go back to the form (e.g. wrong email typed). */
    fun cancelOtp() {
        _ui.value = _ui.value.copy(awaitingOtp = false, otp = "", error = null, info = null)
    }

    /**
     * Exchanges the emailed code for a real session. sessionStatus flips to
     * Authenticated, so AppRoot navigates on its own — same as a normal sign-in.
     */
    fun verifyOtp(msgCodeInvalid: String) {
        val s = _ui.value
        if (s.otp.length != 6) {
            _ui.value = s.copy(error = msgCodeInvalid); return
        }
        _ui.value = s.copy(loading = true, error = null, info = null)
        viewModelScope.launch {
            try {
                Supa.client.auth.verifyEmailOtp(
                    type = OtpType.Email.SIGNUP,
                    email = s.email.trim(),
                    token = s.otp,
                )
                _ui.value = _ui.value.copy(loading = false, awaitingOtp = false, otp = "")
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(loading = false, error = e.message ?: msgCodeInvalid)
            }
        }
    }

    fun resendOtp(msgSent: String, msgRateLimited: String, alsoEnterOtpStep: Boolean = false) {
        val s = _ui.value
        _ui.value = s.copy(loading = true, error = null, info = null)
        viewModelScope.launch {
            try {
                Supa.client.auth.resendEmail(type = OtpType.Email.SIGNUP, email = s.email.trim())
                _ui.value = _ui.value.copy(
                    loading = false,
                    info = msgSent,
                    awaitingOtp = _ui.value.awaitingOtp || alsoEnterOtpStep,
                )
            } catch (e: Exception) {
                // Still show the code step: a code from an earlier attempt is often
                // already in their inbox and remains valid.
                _ui.value = _ui.value.copy(
                    loading = false,
                    error = authError(e, "Could not resend the code.", msgRateLimited),
                    awaitingOtp = _ui.value.awaitingOtp || alsoEnterOtpStep,
                )
            }
        }
    }

    fun signInWithGoogle() {
        _ui.value = _ui.value.copy(loading = true, error = null, info = null)
        viewModelScope.launch {
            try {
                // Opens the browser; the session completes via the deep-link redirect
                // (MainActivity.handleDeeplinks), which flips sessionStatus to Authenticated.
                Supa.client.auth.signInWith(Google)
                _ui.value = _ui.value.copy(loading = false)
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(loading = false, error = e.message ?: "Google sign-in failed.")
            }
        }
    }
}
