package com.hridpindo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.theme.HpTheme

/**
 * Health Connect privacy rationale. Health Connect launches this (via the
 * manifest ACTION_SHOW_PERMISSIONS_RATIONALE intent-filter on Android ≤13 and
 * the VIEW_PERMISSION_USAGE alias on 14+) when the user taps "privacy policy"
 * on the permission sheet — so it must render standalone, with no auth or nav
 * shell behind it.
 */
@Composable
fun HcPrivacyScreen(onClose: () -> Unit) {
    val t = LocalStrings.current
    val c = HpTheme.colors
    Column(
        Modifier.fillMaxSize().background(c.bg).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        HeartBrand(logoSize = 28.dp)
        Spacer(Modifier.height(24.dp))
        Text(t.hcPrivacyTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(12.dp))
        Text(t.hcPrivacyBody, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        HpButton(t.cancel, onClick = onClose)
    }
}
