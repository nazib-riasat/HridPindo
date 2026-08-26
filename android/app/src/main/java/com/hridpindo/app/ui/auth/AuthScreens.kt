package com.hridpindo.app.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.BrandWordmark
import com.hridpindo.app.ui.HeartLogo
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpOutlineButton
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.theme.HpTheme

/**
 * The email-confirmation step. This project has Supabase email confirmation ON,
 * so a fresh signup has no session until the 6-digit code is verified — exactly
 * the two-step flow the web app uses (`src/pages/auth/Signup.jsx`). Shown by both
 * auth screens: after signup, and after a sign-in that fails "Email not confirmed".
 */
@Composable
private fun OtpCard(vm: AuthViewModel, s: AuthUiState) {
    val t = LocalStrings.current
    val c = HpTheme.colors
    HpCard {
        Text(t.verifyEmailTitle, color = c.ink, style = MaterialTheme.typography.titleLarge)
        Text("${t.verifyEmailSubtitle} ${s.email}", color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(18.dp))
        HpTextField(s.otp, vm::onOtp, t.verificationCode, keyboardType = KeyboardType.Number)
        Spacer(Modifier.height(8.dp))
        Text(t.codeHint, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        if (s.error != null) {
            Spacer(Modifier.height(10.dp))
            Text(s.error!!, color = c.alert, style = MaterialTheme.typography.bodySmall)
        }
        if (s.info != null) {
            Spacer(Modifier.height(10.dp))
            Text(s.info!!, color = c.good, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        HpButton(
            if (s.loading) t.verifying else t.verifyAndContinue,
            onClick = { vm.verifyOtp(t.authCodeInvalid) },
            loading = s.loading,
        )
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { vm.resendOtp(t.codeResent, t.authEmailRateLimited) }, enabled = !s.loading) {
            Text(t.resendCode, color = c.accentInk)
        }
        TextButton(onClick = vm::cancelOtp, enabled = !s.loading) {
            Text(t.authBack, color = c.ink2)
        }
    }
}

@Composable
fun LoginScreen(vm: AuthViewModel, onGoSignup: () -> Unit, header: @Composable () -> Unit) {
    val s by vm.ui.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) { header() }
        Column(
            modifier = Modifier.align(Alignment.Center)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).imePadding(),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                HeartLogo(size = 56.dp)
                Spacer(Modifier.height(10.dp))
                BrandWordmark(fontSize = 28.sp)
            }
            Spacer(Modifier.height(26.dp))
            if (s.awaitingOtp) OtpCard(vm, s) else HpCard {
                Text(t.welcomeBack, color = c.ink, style = MaterialTheme.typography.titleLarge)
                Text(t.loginSubtitle, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(18.dp))
                HpTextField(s.email, vm::onEmail, t.email, keyboardType = KeyboardType.Email)
                Spacer(Modifier.height(12.dp))
                HpTextField(s.password, vm::onPassword, t.password, isPassword = true)
                if (s.error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(s.error!!, color = c.alert, style = MaterialTheme.typography.bodySmall)
                }
                if (s.info != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(s.info!!, color = c.good, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(18.dp))
                HpButton(
                    if (s.loading) t.signingIn else t.signIn,
                    onClick = { vm.signIn(t.authEnterCredentials, t.authEmailNotConfirmed, t.authEmailRateLimited) },
                    loading = s.loading,
                )
                Spacer(Modifier.height(10.dp))
                HpOutlineButton(t.continueWithGoogle, onClick = vm::signInWithGoogle, enabled = !s.loading)
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onGoSignup, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("${t.noAccountQ}  ${t.signUp}", color = c.accentInk, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun SignupScreen(vm: AuthViewModel, onGoLogin: () -> Unit, header: @Composable () -> Unit) {
    val s by vm.ui.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) { header() }
        Column(
            modifier = Modifier.align(Alignment.Center)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).imePadding(),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                HeartLogo(size = 56.dp)
                Spacer(Modifier.height(10.dp))
                BrandWordmark(fontSize = 28.sp)
            }
            Spacer(Modifier.height(26.dp))
            if (s.awaitingOtp) OtpCard(vm, s) else HpCard {
                Text(t.signUp, color = c.ink, style = MaterialTheme.typography.titleLarge)
                Text(t.signupSubtitle, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(18.dp))
                HpTextField(s.fullName, vm::onFullName, t.fullName)
                Spacer(Modifier.height(12.dp))
                HpTextField(s.email, vm::onEmail, t.email, keyboardType = KeyboardType.Email)
                Spacer(Modifier.height(12.dp))
                HpTextField(s.password, vm::onPassword, t.password, isPassword = true)
                if (s.error != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(s.error!!, color = c.alert, style = MaterialTheme.typography.bodySmall)
                }
                if (s.info != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(s.info!!, color = c.good, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(18.dp))
                HpButton(if (s.loading) t.creatingAccount else t.signUp, onClick = { vm.signUp(t.authFillAll, t.authPasswordShort, t.authAccountCreated, t.authEmailRateLimited) }, loading = s.loading)
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onGoLogin, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("${t.haveAccountQ}  ${t.signIn}", color = c.accentInk, fontWeight = FontWeight.Bold)
            }
        }
    }
}
