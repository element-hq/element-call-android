/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalLayoutApi::class)

package io.element.android.call.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallHandRequestFailure
import io.element.android.call.api.audio.CallAudioDeviceType
import io.element.android.call.ui.preview.ElementCallPreview
import io.element.android.call.ui.preview.PreviewsDayNight
import io.element.android.call.ui.theme.ElementCallTheme

/**
 * The call, as a product rather than as an instrument.
 *
 * Spotlight above a strip, per the design: one member large - whoever is talking - and everyone else
 * in a grid below. The diagnostics screen this replaces is still reachable from developer settings,
 * because it is what the RTC library feedback was written from.
 */
@Composable
fun ElementCallScreen(
    state: ElementCallScreenState,
    modifier: Modifier = Modifier,
) {
    // Painted from this component's palette, not Material's default, which comes from the host's
    // theme: in a light-themed app the call screen would otherwise be white wherever the tiles do not
    // cover it - the connecting placeholder, and the letterboxing around a portrait video.
    Surface(
        modifier = modifier.fillMaxSize(),
        color = ElementCallTheme.colors.bgCanvas,
    ) {
        // A failed call is over: nothing of it is left to draw but why, and the way out (034 R27).
        val failed = state.connection as? ElementCallConnection.Failed
        if (failed != null) {
            // The bars as the call drew them: left to the window, the status bar's icons went dark on the dark canvas.
            CallSystemBars(isStatusBarHidden = false)
            CallFailure(
                failed = failed,
                joiningFormat = state.joiningFormat,
                onClose = { state.eventSink(ElementCallScreenEvent.HangUp) },
                onUseRoomState = { state.eventSink(ElementCallScreenEvent.UseRoomStateAndClose) },
                // The call is over before the user leaves: nothing resumes on the way back (042 C3).
                onOpenSettings = {
                    state.eventSink(ElementCallScreenEvent.OpenAppSettings)
                    state.eventSink(ElementCallScreenEvent.HangUp)
                },
            )
            return@Surface
        }
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isLandscape = maxWidth > maxHeight
            // The control bar floats over the bottom of the stage in both orientations (spec 003
            // R43), so the stage is told how much of its bottom the bar covers and scrolls its last
            // row clear of it (R44).
            val bottomInset = LocalCallStageTestHooks.current?.bottomInset ?: WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()
            // Sideways, under the preview, the lobby's controls left it a strip: they take a column at the end instead.
            val isLobbySplit = isLandscape && state.lobby != null
            val lobbyPanelWidth = minOf(LOBBY_PANEL_WIDTH, maxWidth / 2)
            // Grown back to the full width at Join, never on a rotation; the same stage, so our renderer stays (045 R49).
            val lobbyPanelShare = remember(isLandscape) { Animatable(if (isLobbySplit) 1f else 0f) }
            LaunchedEffect(isLobbySplit) { lobbyPanelShare.animateTo(if (isLobbySplit) 1f else 0f) }
            val stageWidth = maxWidth - lobbyPanelWidth * lobbyPanelShare.value
            // The lobby's Join line sits under the bar, and the preview's frame stays clear of both (045 R9).
            val controlsClearance = when {
                isLobbySplit -> bottomInset
                state.lobby != null -> CONTROLS_HEIGHT + bottomInset + JOIN_SECTION_HEIGHT
                else -> CONTROLS_HEIGHT + bottomInset
            }
            // The stage has the same bounds in every arrangement, fullscreen included, and the chrome
            // floats over it: a stage that moved or resized when a tile went fullscreen would take the
            // whole grid with it on the first frame of the move (spec 000 R7). Held upright, the top
            // bar is opaque and the grid is arranged below it; held sideways it floats over the tiles,
            // because stacked, the two bars take about two fifths of a phone's landscape height,
            // which is exactly the height the video wanted. One call site, so the scroll offset, the
            // linger and the rest of what the stage remembers survive rotation and fullscreen (003 R63, R66).
            // Ignoring visibility, because the status bar comes and goes with the chrome in landscape
            // (spec 014 R8) and nothing the stage is given may change with the chrome (R4).
            val statusBarTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
            // Kept while the bar is not drawn, so the grid does not move under a fullscreen tile.
            var bannerHeight by remember { mutableStateOf(0.dp) }
            // Kept for the whole lobby, empty or not, so the preview never moves as people come and go (045 R9, R42).
            val lobbySummaryHeight = if (state.lobby != null) LOBBY_SUMMARY_HEIGHT else 0.dp
            val topClearance = if (isLandscape) 0.dp else statusBarTop + TOP_BAR_HEIGHT + bannerHeight + lobbySummaryHeight
            val density = LocalDensity.current
            // Opened by a tap on the lobby's refused microphone or its blocked Join (045 R27).
            var isMicrophoneDialogShown by remember { mutableStateOf(false) }
            val controls = @Composable { controlsModifier: Modifier ->
                Box(
                    modifier = controlsModifier
                        .fillMaxWidth()
                        // Behind the floating controls, so they stay readable over a bright tile.
                        .background(Brush.verticalGradient(listOf(Color.Transparent, ElementCallTheme.colors.controlsScrim))),
                ) {
                    Column(
                        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val cameraFocusRequester = remember { FocusRequester() }
                        var focusesCameraAfterCancel by remember { mutableStateOf(false) }
                        // Cancel leaves with its banner, so keyboard focus goes to the camera it gave back (055 C16).
                        LaunchedEffect(state.isLowBandwidthMode) {
                            if (!state.isLowBandwidthMode && focusesCameraAfterCancel) cameraFocusRequester.requestFocus()
                            focusesCameraAfterCancel = false
                        }
                        AnimatedVisibility(visible = state.showsLowBandwidthBanner, enter = fadeIn(), exit = fadeOut()) {
                            LowBandwidthBanner(
                                onCancel = {
                                    focusesCameraAfterCancel = true
                                    state.eventSink(ElementCallScreenEvent.SetLowBandwidthMode(false))
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        AnimatedVisibility(visible = state.showsRaisedHandBanner, enter = fadeIn(), exit = fadeOut()) {
                            ElementCallRaisedHandBanner(
                                isEnabled = state.isRaiseHandEnabled,
                                onLower = { state.eventSink(ElementCallScreenEvent.ToggleRaisedHand) },
                            )
                        }
                        CallControlsBar(state, onExplainMicrophone = { isMicrophoneDialogShown = true }, cameraFocusRequester = cameraFocusRequester)
                        // Fades at the tap, with the bar growing its other buttons in place (045 R24).
                        var lastLobby by remember { mutableStateOf(state.lobby) }
                        state.lobby?.let { lastLobby = it }
                        AnimatedVisibility(visible = state.lobby != null, enter = fadeIn(), exit = fadeOut() + shrinkVertically()) {
                            lastLobby?.let {
                                CallLobbyJoinSection(lobby = it, eventSink = state.eventSink, onExplainMicrophone = {
                                    isMicrophoneDialogShown =
                                true
                                })
                            }
                        }
                    }
                }
            }
            val reduceMotion = rememberReduceMotion()
            val microphoneAction = (state.lobby as? ElementCallLobbyState.Ready)?.microphoneAction
            if (isMicrophoneDialogShown && microphoneAction != null) {
                MicrophoneNeededDialog(
                    action = microphoneAction,
                    onAction = {
                        isMicrophoneDialogShown = false
                        state.eventSink(
                            when (microphoneAction) {
                                ElementCallLobbyMicrophoneAction.ALLOW -> ElementCallScreenEvent.RequestMicrophonePermission
                                ElementCallLobbyMicrophoneAction.OPEN_SETTINGS -> ElementCallScreenEvent.OpenAppSettings
                            }
                        )
                    },
                    onDismiss = { isMicrophoneDialogShown = false },
                )
            }
            ReportScreenReader(state.eventSink)
            ReportScreenStopped(state.eventSink)
            val fullscreen = state.fullscreenTile
            // One to one, the picture is the whole screen, so upright too the top bar goes with the
            // control bar; with any other count it stays (019 R30, 014 R30).
            val isFullBleed = SmallCallLayout.isFullBleed(state.tiles)
            val isTopBarHideable = isLandscape || isFullBleed
            // Held sideways the status bar stays away, chrome or not: over the picture it has no
            // background of its own, and it tells nothing worth the strip it takes (014 R8, as proposed).
            // One to one upright, it leaves with the top bar.
            CallSystemBars(isStatusBarHidden = isLandscape || isFullBleed && !state.isStageChromeVisible)
            val systemBars = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
            val floatingInsets = FloatingInsets(
                left = systemBars.calculateLeftPadding(LayoutDirection.Ltr),
                top = when {
                    isLandscape -> if (state.isStageChromeVisible) statusBarTop + TOP_BAR_HEIGHT else 0.dp
                    // Into the room the top bar leaves, short of the status bar's strip.
                    isFullBleed && !state.isStageChromeVisible -> statusBarTop - topClearance
                    else -> 0.dp
                },
                right = if (isLobbySplit) 0.dp else systemBars.calculateRightPadding(LayoutDirection.Ltr),
                bottom = if (state.isStageChromeVisible) controlsClearance else bottomInset,
            )

            Box(modifier = Modifier.fillMaxSize()) {
                if (state.tiles.isEmpty()) {
                    ConnectingPlaceholder(state)
                } else {
                    ReportStageOrientation(isLandscape = isLandscape, eventSink = state.eventSink)
                    // Across the panel too, or the stage's edge would cut it.
                    val isGlowShared = lobbyPanelShare.value > 0f
                    if (isGlowShared) StageGlowBand(Modifier.align(Alignment.BottomCenter))
                    CallStage(
                        state = state,
                        controlsClearance = controlsClearance,
                        topClearance = topClearance,
                        fullscreenTop = statusBarTop,
                        floatingInsets = floatingInsets,
                        modifier = Modifier.fillMaxHeight().width(stageWidth),
                        drawsGlow = !isGlowShared,
                    )
                }
                // All the chrome, gone at once rather than slid away when the system is about to shrink the
                // screen into the floating window: what it shrinks should be the call, not its controls.
                val chromeAlpha = if (state.isLeavingForPictureInPicture) 0f else 1f
                // Over the stage and a fullscreen tile, under the controls, with or without them (037 R8).
                // Not at all with animations removed: the sounds still play, from the controller (R6).
                if (!reduceMotion) {
                    ElementCallReactionsOverlay(
                        reactions = state.reactions,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = chromeAlpha },
                    )
                }
                Box(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = chromeAlpha }) {
                    if (!isTopBarHideable) {
                        // Faded rather than removed when a tile goes fullscreen, in step with the stage's scrim: removed
                        // at once, the rows scrolled under it showed until the growing tile covered them (000 R7).
                        AnimatedVisibility(
                            visible = fullscreen == null,
                            enter = fadeIn(tween(FULLSCREEN_SCRIM_OUT_MS)),
                            exit = fadeOut(tween(FULLSCREEN_SCRIM_IN_MS)),
                        ) {
                            // Opaque, so a row scrolled up passes under it; a drag on it is its own, as on the controls (003 B10).
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ElementCallTheme.colors.bgCanvas)
                                    .scrollable(rememberScrollableState { it }, Orientation.Vertical)
                                    .statusBarsPadding(),
                            ) {
                                CallTopBar(state, modifier = Modifier.height(TOP_BAR_HEIGHT))
                                ScreenShareBanner(
                                    state = state,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .onSizeChanged { bannerHeight = with(density) { it.height.toDp() } },
                                )
                                // Above the preview, in a space the lobby always keeps (045 R41, Q8).
                                CallLobbySummary(lobby = state.lobby, isAudioCall = state.isAudioCall, modifier = Modifier.align(Alignment.CenterHorizontally))
                            }
                        }
                    }
                    if (fullscreen != null) {
                        // A tile filling the stage, with no chrome but the HUD when asked for (spec 000 R1, R8).
                        // The status bar keeps the canvas behind it rather than the grid rows under the bar.
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsTopHeight(WindowInsets.statusBarsIgnoringVisibility)
                                .background(ElementCallTheme.colors.bgCanvas),
                        )
                        if (state.isFullscreenChromeVisible) {
                            Box(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)) {
                                CallFullscreenChrome(
                                    tile = fullscreen,
                                    onExitFullscreen = { state.eventSink(ElementCallScreenEvent.ExitFullscreen) },
                                    controls = controls,
                                )
                            }
                        }
                    } else if (isTopBarHideable) {
                        // Both bars over the picture, shown and hidden as one (014 R1, R2; 019 R30).
                        StageChrome(isVisible = state.isStageChromeVisible, edge = Alignment.Top, reduceMotion = reduceMotion) {
                            Box {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(statusBarTop + TOP_BAR_HEIGHT + TOP_SCRIM_EXTENT)
                                        .background(Brush.verticalGradient(listOf(ElementCallTheme.colors.controlsScrim, Color.Transparent))),
                                )
                                CallTopBar(state, modifier = Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility))
                            }
                        }
                        // The banner is not chrome: it stays, and takes the top bar's place while that is away (R3).
                        val bannerTop by animateDpAsState(
                            targetValue = if (state.isStageChromeVisible) TOP_BAR_HEIGHT else 0.dp,
                            animationSpec = tween(CHROME_SLIDE_MS),
                            label = "bannerTop",
                        )
                        // Stacked so a share that is still running when the call becomes one-to-one does
                        // not draw its banner through the duration.
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility)
                                .padding(top = bannerTop),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ScreenShareBanner(state = state)
                            if (!isLobbySplit) CallLobbySummary(lobby = state.lobby, isAudioCall = state.isAudioCall)
                            AnimatedVisibility(
                                visible = state.isStageChromeVisible,
                                enter = fadeIn(tween(CHROME_SLIDE_MS)),
                                exit = fadeOut(tween(CHROME_SLIDE_MS))
                            ) {
                                CallDurationLabel(state = state)
                            }
                        }
                        if (isLobbySplit) {
                            CallLobbyPanel(
                                state = state,
                                onExplainMicrophone = { isMicrophoneDialogShown = true },
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .width(lobbyPanelWidth),
                            )
                        } else {
                            StageChrome(
                                isVisible = state.isStageChromeVisible,
                                edge = Alignment.Bottom,
                                reduceMotion = reduceMotion,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            ) {
                                controls(Modifier)
                            }
                        }
                    } else {
                        CallDurationLabel(
                            state = state,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = topClearance + 12.dp),
                        )
                        // Upright only the control bar goes; the top bar stays (014 R30).
                        StageChrome(
                            isVisible = state.isStageChromeVisible,
                            edge = Alignment.Bottom,
                            reduceMotion = reduceMotion,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            controls(Modifier)
                        }
                    }
                }
                AnnounceLowBandwidthMode(state.isLowBandwidthMode)
                // Over the stage, under what sits at its top: the duration, or the fullscreen tile's exit (034 R35).
                CallInterruptions(
                    interruptions = state.interruptions,
                    isIndicatorVisible = if (fullscreen != null) state.isFullscreenChromeVisible else state.isStageChromeVisible,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(
                            top = when {
                                fullscreen != null -> statusBarTop + 8.dp
                                isTopBarHideable -> statusBarTop + TOP_BAR_HEIGHT + INTERRUPTIONS_BELOW_DURATION
                                else -> topClearance + INTERRUPTIONS_BELOW_DURATION
                            },
                        ),
                )
            }
        }
    }
    if (state.isSettingsSheetDrawn) {
        when (state.settingsSheet) {
            ElementCallSettingsSheet.PREFERENCES -> ElementCallPreferencesSheet(state = state)
            ElementCallSettingsSheet.DEVELOPER_OPTIONS -> ElementCallDeveloperOptionsSheet(state = state)
            null -> Unit
        }
    }
    when (state.presentedSheet) {
        ElementCallSheet.MORE -> ElementCallMoreSheet(state = state)
        ElementCallSheet.REACTIONS -> ElementCallReactionPicker(state = state)
        null -> Unit
    }
    state.handRequestFailure?.let { failure ->
        HandRequestFailureDialog(failure = failure, onDismiss = { state.eventSink(ElementCallScreenEvent.DismissHandRequestFailure) })
    }
}

/**
 * Chrome that slides off the [edge] it sits on, or fades with animations removed (spec 014 R25).
 *
 * Removed once hidden, so it takes no touches and TalkBack cannot reach it, and moved as a whole, so
 * the buttons travel with their background.
 */
@Composable
private fun StageChrome(
    isVisible: Boolean,
    edge: Alignment.Vertical,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val fromTop = edge == Alignment.Top
    val enter: EnterTransition
    val exit: ExitTransition
    if (reduceMotion) {
        enter = fadeIn(tween(CHROME_SLIDE_MS))
        exit = fadeOut(tween(CHROME_SLIDE_MS))
    } else {
        enter = slideInVertically(tween(CHROME_SLIDE_MS)) { if (fromTop) -it else it } + fadeIn(tween(CHROME_SLIDE_MS))
        exit = slideOutVertically(tween(CHROME_SLIDE_MS)) { if (fromTop) -it else it } + fadeOut(tween(CHROME_SLIDE_MS))
    }
    AnimatedVisibility(visible = isVisible, modifier = modifier, enter = enter, exit = exit) {
        content()
    }
}

/** Tells the presenter the stage is up, and each time it changes shape after that (014 R10 to R12). */
@Composable
private fun ReportStageOrientation(isLandscape: Boolean, eventSink: (ElementCallScreenEvent) -> Unit) {
    val currentEventSink by rememberUpdatedState(eventSink)
    val hasAppeared = remember { mutableStateOf(false) }
    LaunchedEffect(isLandscape) {
        currentEventSink(if (hasAppeared.value) StageChromeEvent.StageRotated(isLandscape) else StageChromeEvent.StageAppeared(isLandscape))
        hasAppeared.value = true
    }
}

/** Tells the presenter whether TalkBack is exploring the screen, which keeps the chrome up (014 R24). */
@Composable
private fun ReportScreenReader(eventSink: (ElementCallScreenEvent) -> Unit) {
    val context = LocalContext.current
    val currentEventSink by rememberUpdatedState(eventSink)
    DisposableEffect(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { currentEventSink(StageChromeEvent.ScreenReaderChanged(it)) }
        currentEventSink(StageChromeEvent.ScreenReaderChanged(manager?.isTouchExplorationEnabled == true))
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
}

/** Tells the presenter the screen has gone to the background, which closes the bar's sheets (009 R27). */
@Composable
private fun ReportScreenStopped(eventSink: (ElementCallScreenEvent) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentEventSink by rememberUpdatedState(eventSink)
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) currentEventSink(StageChromeEvent.ScreenStopped) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

/**
 * The screen's system bars: light icons, since the call is always dark, and the status bar hidden
 * while asked to (014 R8). The host's appearance and its status bar come back when the screen goes.
 *
 * The icons are asked for again on every change, because a rotation or the status bar coming back
 * can restore the window's own appearance underneath us.
 */
@Composable
private fun CallSystemBars(isStatusBarHidden: Boolean) {
    if (LocalInspectionMode.current) return
    val view = LocalView.current
    val window = remember(view) { view.context.findActivity()?.window } ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    DisposableEffect(controller) {
        val wasLightStatusBars = controller.isAppearanceLightStatusBars
        val wasLightNavigationBars = controller.isAppearanceLightNavigationBars
        onDispose {
            controller.show(WindowInsetsCompat.Type.statusBars())
            controller.isAppearanceLightStatusBars = wasLightStatusBars
            controller.isAppearanceLightNavigationBars = wasLightNavigationBars
        }
    }
    val orientation = LocalConfiguration.current.orientation
    DisposableEffect(controller, isStatusBarHidden, orientation) {
        if (isStatusBarHidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {}
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Settings, Accessibility, Remove animations: Android's reduce motion (014 R25). */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * Who the call is with, centred as the design has it, with the way out of the screen at the start
 * and the overflow menu at the end.
 *
 * In a DM the room's name *is* the other person's name, but it arrives asynchronously, so until it
 * does the person in the spotlight stands in for it rather than leaving the bar blank.
 */
@Composable
private fun CallTopBar(state: ElementCallScreenState, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        if (state.lobby != null) {
            // "Close", never minimise: the lobby is not a call to come back to (045 R20).
            TextButton(
                onClick = { state.eventSink(ElementCallScreenEvent.HangUp) },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .testTag(ElementCallTestTags.LOBBY_CLOSE),
            ) {
                Text(
                    text = stringResource(R.string.element_call_action_close),
                    style = ElementCallTheme.typography.bodyLgMedium,
                    color = ElementCallTheme.colors.textPrimary,
                )
            }
        } else {
            IconButton(
                onClick = { state.eventSink(ElementCallScreenEvent.Minimize) },
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                Icon(
                    imageVector = ElementCallTheme.icons.minimize,
                    contentDescription = stringResource(R.string.element_call_a11y_minimize_call),
                    tint = ElementCallTheme.colors.iconPrimary,
                )
            }
        }
        CallSettingsMenu(state = state, modifier = Modifier.align(Alignment.CenterEnd))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.Center)
                // Room for the buttons on both sides, so the title is centred on the screen rather
                // than on what is left of it.
                .padding(horizontal = TOP_BAR_BUTTON_ROOM),
        ) {
            Text(
                text = state.roomName ?: state.spotlightTile?.displayName ?: "",
                style = ElementCallTheme.typography.bodyLgMedium,
                color = ElementCallTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.connection is ElementCallConnection.Calling) CallingLabel(isAudioCall = state.isAudioCall)
            // From the lobby our tile is already on the stage, so the joining state is said here, not by a placeholder (045 R23).
            if (state.isJoiningFromLobby) {
                Text(
                    text = state.connection.label(),
                    style = ElementCallTheme.typography.bodySmRegular,
                    color = ElementCallTheme.colors.textSecondary,
                )
            }
        }
    }
}

/** "Calling…" with the call's type, under the room's name while a DM call rings (030 R14). */
@Composable
private fun CallingLabel(isAudioCall: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (isAudioCall) ElementCallTheme.icons.voiceCall else ElementCallTheme.icons.cameraOn,
            contentDescription = null,
            tint = ElementCallTheme.colors.iconSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.element_call_calling),
            style = ElementCallTheme.typography.bodySmRegular,
            color = ElementCallTheme.colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/**
 * How long the call has run, over the top of the stage.
 *
 * Only in a direct message. The design puts it there because there is nothing else to say about a
 * call with two people in it; a group call has the member count in the spotlight instead.
 */
@Composable
private fun CallDurationLabel(state: ElementCallScreenState, modifier: Modifier = Modifier) {
    val isConnected = state.connection is ElementCallConnection.Connected
    if (!state.isDm || !isConnected) return
    Text(
        text = rememberCallDuration(state.connectedAtElapsedMs),
        style = ElementCallTheme.typography.bodyMdMedium,
        color = ElementCallTheme.colors.onOverlay,
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(ElementCallTheme.colors.overlayScrim)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * That your screen is going out, and how to stop it.
 *
 * A banner rather than a tile, and deliberately not a preview in the spotlight. `MediaProjection`
 * captures the whole display *including this app*, so a self view of your own screen contains itself:
 * an infinite corridor of call screens, redrawn thirty times a second, costing a decode and a GL
 * surface to tell you nothing. Every desktop and mobile client avoids it for the same reason.
 *
 * What the person sharing actually needs is confirmation and a way out, both of which are cheap and
 * neither of which needs a frame of video. The system's own screen-recording indicator covers the
 * case where they have left the app entirely - which, when sharing a screen, is most of the time.
 */
@Composable
private fun ScreenShareBanner(state: ElementCallScreenState, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = state.isScreenSharing,
        modifier = modifier,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(ElementCallTheme.colors.sharingBanner)
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = ElementCallTheme.icons.shareScreenActive,
                contentDescription = null,
                tint = ElementCallTheme.colors.onOverlay,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.element_call_sharing_your_screen),
                style = ElementCallTheme.typography.bodySmMedium,
                color = ElementCallTheme.colors.onOverlay,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = { state.eventSink(ElementCallScreenEvent.ToggleScreenShare) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.element_call_action_stop),
                    style = ElementCallTheme.typography.bodySmMedium,
                    color = ElementCallTheme.colors.onOverlay,
                )
            }
        }
    }
}

/**
 * What is happening before there is anyone to show.
 *
 * Distinct from an empty grid on purpose: "connecting" and "a call with nobody in it" look identical
 * if both render as blank, and the first is by far the more common.
 */
@Composable
private fun ConnectingPlaceholder(state: ElementCallScreenState) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = state.connection.label(),
                style = ElementCallTheme.typography.headingMdBold,
                color = ElementCallTheme.colors.textPrimary,
            )
        }
    }
}

/**
 * The buttons sit together in a pill in the middle, as the design has them, in both orientations:
 * spread across the phone they read as unrelated buttons rather than one bar.
 */
@Composable
private fun CallLobbyPanel(state: ElementCallScreenState, onExplainMicrophone: () -> Unit, modifier: Modifier = Modifier) {
    val lobby = state.lobby ?: return
    Column(
        modifier = modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
            .padding(top = TOP_BAR_HEIGHT),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CallLobbySummary(lobby = lobby, isAudioCall = state.isAudioCall)
        CallControlsBar(state, onExplainMicrophone = onExplainMicrophone)
        CallLobbyJoinSection(lobby = lobby, eventSink = state.eventSink, onExplainMicrophone = onExplainMicrophone)
    }
}

@Composable
private fun CallControlsBar(
    state: ElementCallScreenState,
    onExplainMicrophone: () -> Unit,
    modifier: Modifier = Modifier,
    cameraFocusRequester: FocusRequester = remember { FocusRequester() },
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = BAR_VERTICAL_PADDING)
            // The bar is the pill alone, so a drag beside it reaches the stage under it.
            .wrapContentWidth(Alignment.CenterHorizontally)
            // A drag that starts on the bar does not scroll the grid it floats over (spec 003 R45):
            // a state that reports every delta consumed leaves nothing for the stage's scrollable.
            .scrollable(rememberScrollableState { it }, Orientation.Vertical)
            .clip(CircleShape)
            .background(ElementCallTheme.colors.bgSubtleSecondary)
            .padding(PILL_PADDING),
        horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // While the lobby loads nothing is known to show: settings and Close alone work (045 R59).
        val isLoading = state.lobby is ElementCallLobbyState.Loading
        // Refused in the lobby, there is no microphone to mute (045 R27).
        val isMicrophoneRefused = (state.lobby as? ElementCallLobbyState.Ready)?.joinUnavailableReason == ElementCallLobbyJoinBlock.MICROPHONE_REFUSED
        RoundCallButton(
            enabled = !isLoading,
            // Looks unavailable, and a tap says why rather than doing nothing (R27).
            looksDisabled = isMicrophoneRefused,
            onClick = { if (isMicrophoneRefused) onExplainMicrophone() else state.eventSink(ElementCallScreenEvent.ToggleMicrophoneMuted) },
            icon = if (state.isMicrophoneMuted || isMicrophoneRefused) ElementCallTheme.icons.microphoneOff else ElementCallTheme.icons.microphoneOn,
            contentDescription = stringResource(
                if (state.isMicrophoneMuted) R.string.element_call_a11y_unmute_microphone else R.string.element_call_a11y_mute_microphone
            ),
            isActive = state.isMicrophoneMuted,
            stateDescription = if (isMicrophoneRefused) stringResource(R.string.element_call_permission_microphone_title) else null,
        )
        if (state.isLowBandwidthMode) {
            // Off and unavailable, still answering a tap with why (055 R4, R6).
            LowBandwidthExplanation(stringResource(R.string.element_call_low_bandwidth_camera_unavailable)) { explain, explainModifier ->
                RoundCallButton(
                    looksDisabled = true,
                    onClick = explain,
                    icon = ElementCallTheme.icons.cameraOff,
                    contentDescription = stringResource(R.string.element_call_a11y_turn_camera_on),
                    isActive = false,
                    stateDescription = stringResource(R.string.element_call_a11y_unavailable_low_bandwidth),
                    modifier = explainModifier.focusRequester(cameraFocusRequester).testTag(ElementCallTestTags.CAMERA),
                )
            }
        } else {
            // Refused in the lobby, it looks unavailable but still answers a tap, which asks or explains (045 R28, 042 C5).
            val isCameraRefused = (state.lobby as? ElementCallLobbyState.Ready)?.camera == ElementCallLobbyCamera.NOT_ALLOWED
            RoundCallButton(
                enabled = !isLoading,
                looksDisabled = isCameraRefused,
                onClick = { state.eventSink(ElementCallScreenEvent.ToggleCamera) },
                icon = if (state.isCameraEnabled) ElementCallTheme.icons.cameraOn else ElementCallTheme.icons.cameraOff,
                contentDescription = stringResource(
                    if (state.isCameraEnabled) R.string.element_call_a11y_turn_camera_off else R.string.element_call_a11y_turn_camera_on
                ),
                // Same reading as the mic: the highlighted button is the one that is switched off.
                isActive = !state.isCameraEnabled,
                stateDescription = if (isCameraRefused) stringResource(R.string.element_call_a11y_camera_not_allowed) else null,
                modifier = Modifier.focusRequester(cameraFocusRequester).testTag(ElementCallTestTags.CAMERA),
            )
        }
        // Absent in the lobby, the output included (design, 2026-11-25), grown in place at the tap (045 R24).
        AnimatedVisibility(visible = state.lobby == null, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AudioDeviceButton(state)
                CallBarSlotAndHangUp(state)
            }
        }
    }
}

/** The bar's last two places: the slot, grown in and out as it comes and goes, then hang up. */
@Composable
private fun CallBarSlotAndHangUp(state: ElementCallScreenState) {
    val slot = state.barSlot
    // Kept while it shrinks away, so the exit shows the button that is leaving.
    val shownSlot = remember { SlotHolder() }
    if (slot != null) shownSlot.value = slot
    run {
        AnimatedVisibility(visible = slot != null, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
            Row {
                Spacer(Modifier.width(BUTTON_GAP))
                shownSlot.value?.let { CallBarSlot(state, it) }
            }
        }
        Spacer(Modifier.width(BUTTON_GAP))
        RoundCallButton(
            onClick = { state.eventSink(ElementCallScreenEvent.HangUp) },
            icon = ElementCallTheme.icons.endCall,
            contentDescription = stringResource(R.string.element_call_a11y_hang_up),
            isActive = false,
            background = ElementCallTheme.colors.hangUp,
            tint = ElementCallTheme.colors.onOverlay,
        )
    }
}

/** Not snapshot state: written during composition, read only by the same composition. */
@Suppress("UseDataClass") // A mutable cell remembered by identity, never compared.
private class SlotHolder(var value: ElementCallBarSlot? = null)

@Composable
private fun CallBarSlot(state: ElementCallScreenState, slot: ElementCallBarSlot) {
    when (slot) {
        ElementCallBarSlot.More -> RoundCallButton(
            onClick = { state.eventSink(ElementCallScreenEvent.Present(ElementCallSheet.MORE)) },
            icon = ElementCallTheme.icons.overflow,
            contentDescription = stringResource(R.string.element_call_more_title),
            isActive = false,
            modifier = Modifier.testTag(ElementCallTestTags.CONTROLS_MORE),
        )
        is ElementCallBarSlot.Action -> when (slot.action) {
            ElementCallBarAction.RAISED_HAND -> RaiseHandButton(state)
            ElementCallBarAction.REACTIONS -> RoundCallButton(
                onClick = { state.eventSink(ElementCallScreenEvent.Present(ElementCallSheet.REACTIONS)) },
                icon = ElementCallTheme.icons.reaction,
                contentDescription = stringResource(R.string.element_call_a11y_send_reaction),
                isActive = false,
                enabled = state.isReactionControlEnabled,
                modifier = Modifier.testTag(ElementCallTestTags.REACTIONS),
            )
            ElementCallBarAction.SCREEN_SHARE -> if (state.isLowBandwidthMode && !state.isScreenSharing) {
                LowBandwidthExplanation(stringResource(R.string.element_call_low_bandwidth_screen_share_unavailable)) { explain, explainModifier ->
                    RoundCallButton(
                        onClick = explain,
                        icon = ElementCallTheme.icons.shareScreen,
                        contentDescription = stringResource(R.string.element_call_a11y_start_screen_share),
                        isActive = false,
                        looksDisabled = true,
                        stateDescription = stringResource(R.string.element_call_a11y_unavailable_low_bandwidth),
                        modifier = explainModifier.testTag(ElementCallTestTags.SCREEN_SHARE),
                    )
                }
            } else {
                RoundCallButton(
                onClick = { state.eventSink(ElementCallScreenEvent.ToggleScreenShare) },
                icon = if (state.isScreenSharing) ElementCallTheme.icons.shareScreenActive else ElementCallTheme.icons.shareScreen,
                contentDescription = stringResource(
                    if (state.isScreenSharing) R.string.element_call_a11y_stop_screen_share else R.string.element_call_a11y_start_screen_share
                ),
                isActive = state.isScreenSharing,
                enabled = state.isScreenSharing || state.isScreenShareStartEnabled,
                modifier = Modifier.testTag(ElementCallTestTags.SCREEN_SHARE),
            )
            }
            // Only ever behind More, with Reactions beside it.
            ElementCallBarAction.LOW_BANDWIDTH_MODE -> Unit
        }
    }
}

/** Shows the hand as requested, as our tile does; a second tap takes it back (034 C12). */
@Composable
private fun RaiseHandButton(state: ElementCallScreenState) {
    val raisedState = stringResource(R.string.element_call_a11y_hand_raised_state)
    RoundCallButton(
        onClick = { state.eventSink(ElementCallScreenEvent.ToggleRaisedHand) },
        icon = ElementCallTheme.icons.handRaised,
        contentDescription = stringResource(if (state.isHandRaised) R.string.element_call_a11y_lower_hand else R.string.element_call_a11y_raise_hand),
        isActive = state.isHandRaised,
        enabled = state.isRaiseHandEnabled,
        modifier = Modifier
            .semantics { if (state.isHandRaised) stateDescription = raisedState }
            .testTag(ElementCallTestTags.RAISED_HAND),
    )
}

/** A raise or a lower that did not reach the homeserver (009 R22). The button already shows the hand as it is. */
@Composable
private fun HandRequestFailureDialog(failure: ElementCallHandRequestFailure, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.element_call_ok)) }
        },
        text = {
            Text(
                stringResource(
                    when (failure) {
                        ElementCallHandRequestFailure.RAISE -> R.string.element_call_hand_raise_failed
                        ElementCallHandRequestFailure.LOWER -> R.string.element_call_hand_lower_failed
                    }
                )
            )
        },
        containerColor = ElementCallTheme.colors.bgSubtlePrimary,
        textContentColor = ElementCallTheme.colors.textPrimary,
    )
}

@Composable
private fun AudioDeviceButton(state: ElementCallScreenState) {
    var isPickerVisible by remember { mutableStateOf(false) }
    val selectedType = state.selectedAudioDevice?.type ?: CallAudioDeviceType.EARPIECE
    RoundCallButton(
        // The icon is whatever audio is currently coming out of, so the route is readable without
        // opening anything - which is the question people actually have mid-call.
        // Between the earpiece and the speaker alone, a toggle; anything else plugged in, the picker.
        onClick = {
            val other = state.audioDevices.builtInToggleTarget(state.selectedAudioDevice)
            if (other != null) state.eventSink(ElementCallScreenEvent.SelectAudioDevice(other)) else isPickerVisible = true
        },
        icon = selectedType.icon(),
        contentDescription = stringResource(R.string.element_call_audio_output_title),
        // Highlighted when audio goes anywhere but the earpiece - loudspeaker, headset, Bluetooth -
        // as the design has it: the earpiece is the quiet, private default.
        isActive = selectedType != CallAudioDeviceType.EARPIECE,
        enabled = state.audioDevices.isNotEmpty(),
    )
    if (isPickerVisible) {
        AudioDevicePicker(
            devices = state.audioDevices,
            selectedDevice = state.selectedAudioDevice,
            onSelect = { state.eventSink(ElementCallScreenEvent.SelectAudioDevice(it)) },
            onDismiss = { isPickerVisible = false },
        )
    }
}

@Composable
private fun RoundCallButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Drawn as [enabled] false draws it, while still taking a tap. */
    looksDisabled: Boolean = false,
    background: Color? = null,
    tint: Color? = null,
    stateDescription: String? = null,
) {
    val looksEnabled = enabled && !looksDisabled
    val resolvedBackground = background
        // Darker than the pill it sits in, which is bgSubtleSecondary.
        ?: if (isActive && looksEnabled) ElementCallTheme.colors.controlActiveBackground else ElementCallTheme.colors.bgCanvas
    val resolvedTint = when {
        // Resting, with a faint glyph: the theme has no disabled colour, and adding one would change a port every host fills.
        !looksEnabled -> ElementCallTheme.colors.iconSecondary.copy(alpha = DISABLED_ALPHA)
        tint != null -> tint
        isActive -> ElementCallTheme.colors.controlActiveContent
        else -> ElementCallTheme.colors.iconPrimary
    }
    val unavailable = stringResource(R.string.element_call_a11y_unavailable)
    // A dark button over a dark tile would be only its icon; the ring tells it apart from what it
    // floats over, as the design draws it. The light and the coloured ones stand out on their own.
    val hasRing = background == null && !(isActive && looksEnabled)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            // Said rather than only drawn: a screen reader user needs to know why the tap does nothing (034 R15).
            .semantics {
                if (!enabled) {
                    this.stateDescription = unavailable
                } else if (stateDescription != null) {
                    this.stateDescription = stateDescription
                }
            }
            .size(BUTTON_SIZE)
            .clip(CircleShape)
            .background(resolvedBackground)
            .then(if (hasRing) Modifier.border(1.dp, ElementCallTheme.colors.borderControl, CircleShape) else Modifier),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedTint,
        )
    }
}

/**
 * As the design has it. The bar holds at most five - microphone, camera, audio output, the slot, hang up; switching camera
 * is on our own tile - and five 48dp circles make a 288dp pill, inside the narrowest phone either way up (009 R17).
 */
private val BUTTON_SIZE = 48.dp

private const val DISABLED_ALPHA = 0.4f

/** Clear of the duration label, which sits 12dp into the stage. */
private val INTERRUPTIONS_BELOW_DURATION = 40.dp

/** Between the buttons in the pill. */
private val BUTTON_GAP = 8.dp

/** Between the pill's edge and the buttons. */
private val PILL_PADDING = 8.dp

/** Above and below the pill. */
private val BAR_VERTICAL_PADDING = 14.dp

/** What the placeholder says about the connection while there is nobody to show. */
@Composable
private fun ElementCallConnection.label(): String = when (this) {
    is ElementCallConnection.Lobby,
    ElementCallConnection.RequestingPermission,
    ElementCallConnection.Joining,
    ElementCallConnection.ConnectingMedia -> stringResource(R.string.element_call_connecting)
    is ElementCallConnection.Calling -> stringResource(R.string.element_call_calling)
    is ElementCallConnection.RingNotSent -> stringResource(R.string.element_call_ring_not_sent)
    ElementCallConnection.Connected -> stringResource(R.string.element_call_call_in_progress)
    is ElementCallConnection.Failed -> failure.title()
    ElementCallConnection.Ended -> stringResource(R.string.element_call_call_ended)
}

/** The controls bar's height: its vertical padding either side of the pill. What the stage keeps its last row clear of. */
private val CONTROLS_HEIGHT = BAR_VERTICAL_PADDING + PILL_PADDING + BUTTON_SIZE + PILL_PADDING + BAR_VERTICAL_PADDING

/** How long the chrome takes to slide away or back (014 R25). */
private const val CHROME_SLIDE_MS = 250

/** How far the landscape top bar's scrim runs past the bar, so it fades out over the picture rather than ending in an edge. */
private val TOP_SCRIM_EXTENT = 24.dp

/** The top bar's height: an icon button and the bar's padding either side of it. */
private val TOP_BAR_HEIGHT = 56.dp

/** The lobby's column of controls beside its preview, held sideways; at most half the screen. */
private val LOBBY_PANEL_WIDTH = 320.dp

/** An icon button's width plus the bar's own padding, kept clear on both sides of the title. */
private val TOP_BAR_BUTTON_ROOM = 52.dp

@PreviewsDayNight
@Composable
internal fun ElementCallScreenPreview(@PreviewParameter(ElementCallScreenStatePreviewParam::class) state: ElementCallScreenState) = ElementCallPreview {
    ElementCallScreen(state = state)
}
