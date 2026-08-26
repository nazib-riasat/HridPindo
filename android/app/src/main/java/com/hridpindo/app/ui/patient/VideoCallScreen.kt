package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.KeepScreenOn
import io.agora.rtc2.ChannelMediaOptions
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import io.agora.rtc2.video.VideoCanvas
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Patient side of a video consultation, on the SAME Agora channel scheme as the
 * web app (`consult-<consultationId>`; uid = the app users.id) — the doctor joins
 * from the web `VideoCall.jsx`. The RTC token + app id come from the existing
 * `agora-token` Edge Function (caller's JWT verified; participant check applies),
 * so no Agora credentials live in the APK.
 */
data class CallUi(
    val joined: Boolean = false,
    val remoteUid: Int? = null,
    val muted: Boolean = false,
    val camOff: Boolean = false,
    val error: String? = null,
)

class VideoCallViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(CallUi())
    val s = _s.asStateFlow()

    private var engine: RtcEngine? = null
    private var channel = ""
    private var myUid = 0
    private var started = false
    private var pendingLocal: SurfaceView? = null

    private val handler = object : IRtcEngineEventHandler() {
        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            _s.update { it.copy(joined = true) }
        }

        override fun onUserJoined(uid: Int, elapsed: Int) {
            _s.update { it.copy(remoteUid = uid) }
        }

        override fun onUserOffline(uid: Int, reason: Int) {
            _s.update { st -> if (st.remoteUid == uid) st.copy(remoteUid = null) else st }
        }

        override fun onTokenPrivilegeWillExpire(token: String?) {
            renewToken()
        }
    }

    fun start(consultId: Int) {
        if (started) return
        started = true
        viewModelScope.launch {
            try {
                val uid = PatientRepo.appUserId() ?: throw IllegalStateException("Not signed in.")
                myUid = uid
                channel = "consult-$consultId"
                val resp = PatientRepo.agoraToken(channel, uid)
                val token = resp.token
                val appId = resp.appId
                if (token == null || appId.isNullOrBlank()) {
                    throw IllegalStateException(resp.error ?: "Could not get a call token.")
                }
                val cfg = RtcEngineConfig().apply {
                    mContext = getApplication()
                    mAppId = appId
                    mEventHandler = handler
                }
                val e = RtcEngine.create(cfg)
                engine = e
                e.enableVideo()
                e.startPreview()
                pendingLocal?.let { bindLocal(it) }
                val opts = ChannelMediaOptions().apply {
                    channelProfile = Constants.CHANNEL_PROFILE_COMMUNICATION
                    clientRoleType = Constants.CLIENT_ROLE_BROADCASTER
                    publishCameraTrack = true
                    publishMicrophoneTrack = true
                    autoSubscribeAudio = true
                    autoSubscribeVideo = true
                }
                e.joinChannel(token, channel, uid, opts)
            } catch (ex: Exception) {
                _s.update { it.copy(error = ex.message ?: "Call failed.") }
            }
        }
    }

    fun bindLocal(view: SurfaceView) {
        pendingLocal = view
        engine?.setupLocalVideo(VideoCanvas(view, VideoCanvas.RENDER_MODE_HIDDEN, 0))
    }

    fun bindRemote(view: SurfaceView, uid: Int) {
        engine?.setupRemoteVideo(VideoCanvas(view, VideoCanvas.RENDER_MODE_HIDDEN, uid))
    }

    private fun renewToken() {
        viewModelScope.launch {
            runCatching {
                PatientRepo.agoraToken(channel, myUid).token?.let { engine?.renewToken(it) }
            }
        }
    }

    fun toggleMute() {
        val muted = !_s.value.muted
        engine?.muteLocalAudioStream(muted)
        _s.update { it.copy(muted = muted) }
    }

    fun toggleCamera() {
        val off = !_s.value.camOff
        engine?.enableLocalVideo(!off)
        engine?.muteLocalVideoStream(off)
        _s.update { it.copy(camOff = off) }
    }

    fun leave() {
        engine?.let {
            runCatching {
                it.stopPreview()
                it.leaveChannel()
            }
        }
        engine = null
        pendingLocal = null
        if (started) RtcEngine.destroy()
        started = false
        _s.value = CallUi()
    }

    override fun onCleared() {
        leave()
    }
}

@Composable
fun VideoCallScreen(consultId: Int, onEnd: () -> Unit, vm: VideoCallViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val context = LocalContext.current

    fun granted() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    var hasPerms by remember { mutableStateOf(granted()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        hasPerms = res.values.all { it }
    }

    LaunchedEffect(Unit) {
        if (!hasPerms) permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    LaunchedEffect(hasPerms) { if (hasPerms) vm.start(consultId) }
    DisposableEffect(Unit) { onDispose { vm.leave() } }
    KeepScreenOn(true)

    // Intentional fixed dark call chrome — same treatment as the web VideoCall overlay.
    Box(Modifier.fillMaxSize().background(Color(0xFF0B1220))) {
        if (!hasPerms) {
            Column(
                Modifier.align(Alignment.Center).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(t.videoPermNeeded, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                HpButton(t.grantPermission, onClick = {
                    permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                })
            }
        } else {
            val remoteUid = s.remoteUid
            if (remoteUid != null) {
                key(remoteUid) {
                    AndroidView(
                        factory = { ctx -> SurfaceView(ctx).also { vm.bindRemote(it, remoteUid) } },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Text(
                    s.error ?: if (s.joined) t.videoWaiting else t.videoConnecting,
                    color = if (s.error != null) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 28.dp),
                )
            }

            // Local self-view (picture-in-picture).
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply { setZOrderMediaOverlay(true) }.also { vm.bindLocal(it) }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(110.dp, 150.dp)
                    .clip(RoundedCornerShape(14.dp)),
            )

            Row(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CallControl(
                    icon = if (s.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                    active = s.muted,
                    onClick = vm::toggleMute,
                )
                CallControl(
                    icon = if (s.camOff) Icons.Outlined.VideocamOff else Icons.Outlined.Videocam,
                    active = s.camOff,
                    onClick = vm::toggleCamera,
                )
                CallControl(
                    icon = Icons.Outlined.CallEnd,
                    bg = Color(0xFFDC2626),
                    fg = Color.White,
                    contentDescription = t.endCall,
                    onClick = { vm.leave(); onEnd() },
                )
            }
        }
    }
}

@Composable
private fun CallControl(
    icon: ImageVector,
    onClick: () -> Unit,
    active: Boolean = false,
    bg: Color = if (active) Color(0xFFFBBF24) else Color(0x33FFFFFF),
    fg: Color = if (active) Color(0xFF111111) else Color.White,
    contentDescription: String? = null,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(56.dp).clip(CircleShape).background(bg),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = fg)
    }
}
