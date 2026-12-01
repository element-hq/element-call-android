/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallController
import io.element.android.call.api.ElementCallSnapshot
import io.element.android.call.api.ElementCallWindowRect
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcDetailWindow
import io.element.android.call.api.rtc.MatrixRtcScreenCaptureToken
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.ui.util.KeepScreenOn
import timber.log.Timber

/**
 * The call as [ElementCallActivity] draws it: the full screen, or the one tile in picture-in-picture.
 *
 * A floating window is a couple of centimetres of screen, so picture-in-picture draws the one thing worth
 * seeing and nothing else.
 */
@Composable
internal fun ElementCallWindow(
    controller: ElementCallController,
    isInPictureInPicture: Boolean,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    /** The app's page in the system settings (042 R7, R11). */
    onOpenAppSettings: () -> Unit,
    /** The system is about to shrink the screen without waiting for us: Home, from Android 12. */
    isLeavingForPictureInPicture: Boolean = false,
    /** The window's content is on screen, so the system can take its picture to shrink. */
    onPictureInPictureShow: () -> Unit = {},
) {
    val current = controller.state.collectAsState().value ?: return
    val spotlightMemory = rememberCallSpotlightMemory(controller)
    CallLayoutEffects(controller = controller, current = current, spotlightMemory = spotlightMemory)
    val entry = controller.pictureInPictureEntry.collectAsState().value
    if (isInPictureInPicture) {
        UnmountedStageWindow(controller = controller, current = current, spotlightMemory = spotlightMemory, isStageMounted = false)
    } else {
        CallScreenWindow(
            controller = controller,
            current = current,
            spotlightMemory = spotlightMemory,
            isLeavingForPictureInPicture = isLeavingForPictureInPicture,
            onMinimize = onMinimize,
            onClose = onClose,
            onOpenAppSettings = onOpenAppSettings,
        )
    }
    // One call site for the way in and the window, so the renderer that drew the way in carries on in the
    // window: a new one would be black until its first frame, which is what the system would shrink.
    var pictureInPictureSize by remember { mutableStateOf(IntSize.Zero) }
    if (isInPictureInPicture) PictureInPictureVideoConstraints(controller, current, spotlightMemory, pictureInPictureSize)
    if (isInPictureInPicture || entry != null) {
        // Unseen until it shows something, so the call stays on screen rather than a black renderer.
        var isShown by remember { mutableStateOf(false) }
        // Over black on the way in: the system crops the whole screen down onto the rectangle as it shrinks it,
        // so what is around it shows for the first frames, and that should not be the grid or its chrome.
        AtWindowRect(
            rect = entry.takeUnless { isInPictureInPicture },
            modifier = Modifier
                .graphicsLayer { alpha = if (isShown || isInPictureInPicture) 1f else 0f }
                .background(Color.Black)
                .onSizeChanged { pictureInPictureSize = it },
        ) {
            ElementCallPictureInPictureContent(
                call = current,
                videoFrames = controller::videoFrames,
                spotlightId = spotlightMemory.spotlightId,
                onShow = {
                    isShown = true
                    onPictureInPictureShow()
                },
            )
        }
    }
}

/** With the stage gone, the window constrains the one stream it draws: the core pauses a remote video nobody has asked for. */
@Composable
private fun PictureInPictureVideoConstraints(
    controller: ElementCallController,
    current: ElementCallSnapshot,
    spotlightMemory: CallSpotlightMemory,
    size: IntSize,
) {
    val shown = current.pictureInPictureCandidate(spotlightMemory.spotlightId)?.takeIf { it.hasVideo && !it.isLocal }
    val last = remember { mutableStateOf<PictureInPictureCandidate?>(null) }
    LaunchedEffect(shown?.id, size) {
        last.value?.takeIf { it.id != shown?.id }?.let { controller.setVideoConstraints(it.id.memberId, it.kind, MatrixRtcVideoConstraints.Paused) }
        last.value = shown
        if (shown == null || size.width <= 0 || size.height <= 0) return@LaunchedEffect
        controller.setVideoConstraints(shown.id.memberId, shown.kind, MatrixRtcVideoConstraints.live(widthPx = size.width, heightPx = size.height))
    }
}

/** [content] at exactly [rect] of the window wherever this is composed, or over all of it with no [rect]; [modifier] is the whole window's. */
@Composable
private fun AtWindowRect(rect: ElementCallWindowRect?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    Box(modifier = modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow().round() }) {
        Box(
            modifier = if (rect == null) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .offset { IntOffset(rect.left - origin.x, rect.top - origin.y) }
                    .layout { measurable, _ ->
                        val placeable = measurable.measure(Constraints.fixed(rect.width, rect.height))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
            },
        ) {
            content()
        }
    }
}

/**
 * What the call needs from the layout wherever it is drawn, the bar included: the small layout's threshold,
 * and the window that keeps following the speaker while the screen is gone (019 R15).
 */
@Composable
internal fun CallLayoutEffects(
    controller: ElementCallController,
    current: ElementCallSnapshot,
    spotlightMemory: CallSpotlightMemory,
) {
    LaunchedEffect(controller) { controller.setRankingThreshold(SmallCallLayout.RANKING_THRESHOLD) }
    val tiles = remember(current) { current.callTiles() }
    LaunchedEffect(tiles) {
        if (!SmallCallLayout.applies(tiles)) return@LaunchedEffect
        val speaker = SmallCallLayout.speaker(tiles, spotlightMemory.smallCallSpeakerId)
        spotlightMemory.smallCallSpeakerId = speaker
        spotlightMemory.spotlightId = SmallCallLayout.pictureInPictureTile(tiles, speaker)?.id
    }
}

/**
 * The detail window while the stage is unmounted - minimised, or in Picture in Picture: the head of
 * the order plus the tile shown, and nothing else composed (contract B8). The stage declares its own
 * while it is mounted, and this must not compete with it: [isStageMounted] is false only once the
 * stage is gone, exit animation included, or the two would take turns for as long as it runs.
 */
@Composable
internal fun UnmountedStageWindow(
    controller: ElementCallController,
    current: ElementCallSnapshot,
    spotlightMemory: CallSpotlightMemory,
    isStageMounted: Boolean,
) {
    val shown = current.pictureInPictureCandidate(spotlightMemory.spotlightId)?.takeUnless { it.isRingingCallee }?.id
    LaunchedEffect(isStageMounted, shown) {
        if (isStageMounted) return@LaunchedEffect
        controller.setComposedTiles(setOfNotNull(shown))
        controller.setDetailWindow(MatrixRtcDetailWindow(ranks = HEAD_RANGE, also = setOfNotNull(shown)))
    }
}

@Composable
private fun CallScreenWindow(
    controller: ElementCallController,
    current: ElementCallSnapshot,
    spotlightMemory: CallSpotlightMemory,
    isLeavingForPictureInPicture: Boolean,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val permissions = rememberCallPermissions(controller = controller, current = current)
    val navigator = remember(permissions) {
        object : ElementCallNavigator {
            override fun close() = onClose()

            override fun minimize() = onMinimize()

            override fun requestCameraPermission() = permissions.requestCamera()

            override fun openAppSettings() = onOpenAppSettings()

            override fun requestScreenCapture() = permissions.requestScreenCapture()

            override fun requestMicrophonePermission() = permissions.requestMicrophone()

            override val canRequestMicrophonePermission: Boolean get() = permissions.canRequestMicrophone
        }
    }

    // The call screen is something you look at without touching - a video tile, someone else's
    // shared screen - so the display timing out mid-call is a bug rather than a saving. Audio held
    // to the ear is already handled: the proximity wake lock blanks the screen deliberately.
    KeepScreenOn(keepScreenOn = current.isMaximized)

    // The stage counts as mounted until its exit animation has finished, see UnmountedStageWindow.
    val maximizedState = remember { MutableTransitionState(current.isMaximized) }
    maximizedState.targetState = current.isMaximized
    UnmountedStageWindow(
        controller = controller,
        current = current,
        spotlightMemory = spotlightMemory,
        isStageMounted = maximizedState.currentState || maximizedState.targetState,
    )
    MaximizedCall(
        visibleState = maximizedState,
        controller = controller,
        navigator = navigator,
        spotlightMemory = spotlightMemory,
        isLeavingForPictureInPicture = isLeavingForPictureInPicture,
    )
    if (permissions.isCameraRefusedDialogVisible) {
        CameraRefusedDialog(
            onOpenSettings = {
                permissions.dismissCameraRefusedDialog()
                onOpenAppSettings()
            },
            onDismiss = permissions.dismissCameraRefusedDialog,
        )
    }

    if (current.connection is ElementCallConnection.Lobby) {
        // Closes the lobby, never minimises it (045 R20).
        BackHandler(onBack = controller::hangUp)
    } else if (current.isMaximized) {
        BackHandler(onBack = onMinimize)
    }
}

internal class CallPermissions(
    val requestCamera: () -> Unit,
    val requestScreenCapture: () -> Unit,
    /** The lobby's refused microphone, asked again (045 R27). */
    val requestMicrophone: () -> Unit,
    /** Whether the system would still show its microphone request: read after each answer and on return. */
    canRequestMicrophone: State<Boolean>,
    /** A camera tap the system refused without asking: explained, since nothing else would show (042 R11). */
    isCameraRefusedDialogVisible: State<Boolean>,
    val dismissCameraRefusedDialog: () -> Unit,
) {
    val isCameraRefusedDialogVisible by isCameraRefusedDialogVisible
    val canRequestMicrophone by canRequestMicrophone
}

/** Whether a refusal came from the system without its dialog: the "denied, don't ask again" state (042 R11). */
internal fun isRefusedWithoutAsking(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean) = !granted && !rationaleBefore && !rationaleAfter

/**
 * Asks for the microphone, and the camera on a video call, as the call needs them. Here rather than in the
 * controller because only an Activity can ask; the controller keeps the `RequestingPermission` state and
 * the idempotent answers.
 */
@Composable
internal fun rememberCallPermissions(controller: ElementCallController, current: ElementCallSnapshot): CallPermissions {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // After a first refusal the system still asks; after a second, or "don't ask again", it answers alone (045 R27).
    val canRequestMicrophone = remember { mutableStateOf(false) }
    val microphoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.setMicrophonePermissionGranted(granted)
        canRequestMicrophone.value = activity.shouldShowRationale(Manifest.permission.RECORD_AUDIO)
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.setCameraPermissionGranted(granted)
    }
    // A refusal can only be told apart from a dialog the user answered after the fact: Android does not say beforehand
    // whether a request will show anything.
    val isCameraRefusedDialogVisible = rememberSaveable { mutableStateOf(false) }
    var cameraRationaleBefore by remember { mutableStateOf(false) }
    val cameraTapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.setCameraPermissionGranted(granted)
        if (granted) {
            // The tap is the ask: a voice call tapped while joining has no call yet to turn the camera on in (042 R3).
            controller.setCameraEnabled(true)
        } else if (isRefusedWithoutAsking(granted, cameraRationaleBefore, activity.shouldShowCameraRationale())) {
            isCameraRefusedDialogVisible.value = true
        }
    }
    // Not a permission request: the screen-capture dialog returns an Intent that *is* the grant,
    // single-use, so there is nothing to remember and nothing to check before asking. A refusal
    // comes back as a non-OK result code and simply means no share.
    val screenCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val resultData = result.data
        if (result.resultCode == Activity.RESULT_OK && resultData != null) {
            controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(resultData))
        } else {
            Timber.i("ElementCall: screen capture was refused")
        }
    }

    // Keyed on the state that needs answering rather than on the call, so it asks once and does
    // not ask again on every recomposition of a call that is already connected.
    // The lobby asks once it has loaded, never while it loads, in 042's order (045 R26, R59).
    val isLobbyLoaded = (current.connection as? ElementCallConnection.Lobby)?.isLoading == false
    // Once per lobby: a format change loads it again, and is not a reason to ask again (C23).
    var hasLobbyAsked by remember { mutableStateOf(false) }
    LaunchedEffect(isLobbyLoaded) {
        if (!isLobbyLoaded || hasLobbyAsked) return@LaunchedEffect
        hasLobbyAsked = true
        if (context.isGranted(Manifest.permission.RECORD_AUDIO)) {
            controller.setMicrophonePermissionGranted(true)
        } else {
            microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    // Then the camera, only if it starts on and the microphone was granted (R26, 042 C4).
    LaunchedEffect(isLobbyLoaded, current.isMicrophonePermissionGranted) {
        if (!isLobbyLoaded || !current.isMicrophonePermissionGranted) return@LaunchedEffect
        if (!current.isCameraEnabled || current.isCameraPermissionGranted) return@LaunchedEffect
        if (context.isGranted(Manifest.permission.CAMERA)) {
            controller.setCameraPermissionGranted(true)
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    // Back from the settings: a microphone granted there enables Join at once; a camera only waits for the next tap (R29).
    val isInLobby = current.connection is ElementCallConnection.Lobby
    val latest by rememberUpdatedState(current)
    LifecycleResumeEffect(isInLobby) {
        if (isInLobby) {
            if (context.isGranted(Manifest.permission.RECORD_AUDIO) && !latest.isMicrophonePermissionGranted) controller.setMicrophonePermissionGranted(true)
            if (context.isGranted(Manifest.permission.CAMERA) && !latest.isCameraPermissionGranted) controller.setCameraPermissionGranted(true)
            canRequestMicrophone.value = activity.shouldShowRationale(Manifest.permission.RECORD_AUDIO)
        }
        onPauseOrDispose {}
    }

    LaunchedEffect(current.connection) {
        if (current.connection != ElementCallConnection.RequestingPermission) return@LaunchedEffect
        if (context.isGranted(Manifest.permission.RECORD_AUDIO)) {
            controller.setMicrophonePermissionGranted(true)
        } else {
            microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // A video call needs the camera from the moment it connects, so it is asked for up front, after
    // the microphone so the user answers one dialog at a time. A denial is final: the keys do not
    // change, so this does not ask again for the rest of the call.
    // The intent the core settled, which a call opened without a choice waits for (045 R17).
    LaunchedEffect(current.settledIntent, current.isMicrophonePermissionGranted) {
        // A call opened on the lobby asked there.
        if (current.callData.showsLobby) return@LaunchedEffect
        if (current.settledIntent != MatrixRtcCallIntent.VIDEO || !current.isMicrophonePermissionGranted) return@LaunchedEffect
        if (current.isCameraPermissionGranted) return@LaunchedEffect
        if (context.isGranted(Manifest.permission.CAMERA)) {
            controller.setCameraPermissionGranted(true)
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    return remember(controller) {
        CallPermissions(
            requestCamera = {
                if (context.isGranted(Manifest.permission.CAMERA)) {
                    controller.setCameraPermissionGranted(true)
                    // The tap is the ask: in the lobby a grant only records, so a camera allowed in settings comes on here (042 R12).
                    controller.setCameraEnabled(true)
                } else {
                    cameraRationaleBefore = activity.shouldShowCameraRationale()
                    cameraTapLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            requestScreenCapture = {
                val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                if (projectionManager == null) {
                    Timber.w("ElementCall: no MediaProjectionManager, cannot share the screen")
                } else {
                    screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent())
                }
            },
            isCameraRefusedDialogVisible = isCameraRefusedDialogVisible,
            dismissCameraRefusedDialog = { isCameraRefusedDialogVisible.value = false },
            requestMicrophone = { microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            canRequestMicrophone = canRequestMicrophone,
        )
    }
}

private fun Activity?.shouldShowCameraRationale() = shouldShowRationale(Manifest.permission.CAMERA)

private fun Activity?.shouldShowRationale(permission: String) =
    this != null && ActivityCompat.shouldShowRequestPermissionRationale(this, permission)

private fun Context.isGranted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/**
 * The call, covering the window. It grows out of the top, where the bar it came from is docked, so a
 * call minimized and restored inside one window reads as one thing changing size.
 */
@Composable
private fun MaximizedCall(
    visibleState: MutableTransitionState<Boolean>,
    controller: ElementCallController,
    navigator: ElementCallNavigator,
    spotlightMemory: CallSpotlightMemory,
    isLeavingForPictureInPicture: Boolean,
) {
    AnimatedVisibility(
        visibleState = visibleState,
        enter = fadeIn(MAXIMIZE_FADE_SPEC) + scaleIn(MAXIMIZE_SCALE_SPEC, initialScale = MAXIMIZE_SCALE, transformOrigin = FROM_THE_BAR),
        exit = fadeOut(MAXIMIZE_FADE_SPEC) + scaleOut(MAXIMIZE_SCALE_SPEC, targetScale = MAXIMIZE_SCALE, transformOrigin = FROM_THE_BAR),
    ) {
        val state = rememberElementCallScreenState(controller = controller, navigator = navigator, spotlightMemory = spotlightMemory)
        ElementCallScreen(state = state.copy(isLeavingForPictureInPicture = isLeavingForPictureInPicture), modifier = Modifier.fillMaxSize())
    }
}

/** The top edge, where the minimized bar is docked. */
private val FROM_THE_BAR = TransformOrigin(pivotFractionX = 0.5f, pivotFractionY = 0f)

/** Barely a shrink: anything more turns "this got bigger" into "this flew in from somewhere". */
private const val MAXIMIZE_SCALE = 0.93f

private val MAXIMIZE_SCALE_SPEC = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/** Faster than the scale, so what is underneath is covered before the screen finishes settling. */
private val MAXIMIZE_FADE_SPEC = tween<Float>(durationMillis = 140)
