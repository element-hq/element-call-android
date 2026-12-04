/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)

package io.element.android.call.ui

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.call.api.ElementCallController
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcStreamKind
import io.element.android.call.api.rtc.MatrixRtcStreamRef
import io.element.android.call.api.rtc.MatrixRtcTileKind
import io.element.android.call.api.rtc.id.RoomId
import io.element.android.call.impl.ElementCallStack
import io.element.android.call.test.FakeElementCallLifecycleListener
import io.element.android.call.test.FakeElementCallRoomContextProvider
import io.element.android.call.test.FakeMatrixBackend
import io.element.android.call.test.FakeMatrixRtcClient
import io.element.android.call.test.aRoster
import io.element.android.call.test.aTile
import io.element.android.call.test.audio.FakeAudioFocus
import io.element.android.call.test.audio.FakeCallAudioDeviceController
import io.element.android.call.test.scenario.ScriptedMatrixRtcCall
import io.element.android.call.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * A share that arrives while another is shown starts paused, off the spotlight's page; a swipe to it shows it and asks for
 * its video (003 R22, R24), in Low bandwidth mode as out of it (055 R21). Real swipes, through the real controller and stage.
 */
class HeroSwipeTest : RobolectricTest() {
    @Test
    fun `a share started during Low bandwidth mode is received once swiped to`() = play(isLowBandwidthMode = true)

    @Test
    fun `a share that arrives ahead of the shown one is received once swiped to`() = play(isLowBandwidthMode = false)

    private fun play(isLowBandwidthMode: Boolean) {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val controllerJob = SupervisorJob()
        runAndroidComposeUiTest<ComponentActivity>(effectContext = dispatcher) {
            mainClock.autoAdvance = false
            val application = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(application).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            val client = FakeMatrixRtcClient()
            val controller = ElementCallStack.Builder(application, FakeMatrixBackend())
                .rtcClient(client)
                .audioDeviceController(FakeCallAudioDeviceController())
                .audioFocus(FakeAudioFocus(requestAudioFocusResult = {}, releaseAudioFocusResult = {}))
                .roomContext(FakeElementCallRoomContextProvider())
                .lifecycleListener(FakeElementCallLifecycleListener())
                .build(CoroutineScope(dispatcher + controllerJob))
                .controller
            val hooks = CallStageTestHooks()
            setContent {
                CompositionLocalProvider(LocalInspectionMode provides true, LocalCallStageTestHooks provides hooks) {
                    Box(modifier = Modifier.requiredSize(393.dp, 820.dp)) {
                        ElementCallWindow(controller = controller, isInPictureInPicture = false, onMinimize = {}, onClose = {}, onOpenAppSettings = {})
                    }
                }
            }
            controller.startCall(
                ElementCallData(RoomId("!room:example.com"), MatrixRtcCallIntent.VIDEO, isStartingCall = true, isDm = false, skipsLobby = true)
            )
            settle(scheduler)
            controller.setMicrophonePermissionGranted(true)
            controller.setCameraPermissionGranted(true)
            mainClock.advanceTimeBy(2_000)
            settle(scheduler)
            try {
                swipeBetweenShares(client, controller, hooks, scheduler, isLowBandwidthMode)
            } finally {
                controllerJob.cancel()
                settle(scheduler)
            }
        }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.swipeBetweenShares(
        client: FakeMatrixRtcClient,
        controller: ElementCallController,
        hooks: CallStageTestHooks,
        scheduler: TestCoroutineScheduler,
        isLowBandwidthMode: Boolean,
    ) {
        val session = ScriptedMatrixRtcCall(client)
        session.start()
        val people = arrayOf(aTile(SHARER), aTile(OTHER), aTile(LATE_SHARER))
        session.call.pushRoster(aRoster(aTile(SHARER, MatrixRtcTileKind.SCREEN_SHARE), *people))
        settle(scheduler)
        if (isLowBandwidthMode) controller.setLowBandwidthMode(true)
        settle(scheduler)

        // The core ranks the newest share first: it arrives on the page before the one shown.
        session.call.pushRoster(aRoster(aTile(LATE_SHARER, MatrixRtcTileKind.SCREEN_SHARE), aTile(SHARER, MatrixRtcTileKind.SCREEN_SHARE), *people))
        settle(scheduler)
        val late = MatrixRtcStreamRef(LATE_SHARER, MatrixRtcStreamKind.SCREEN_SHARE)
        assertWithMessage("shown first").that(hooks.spotlightTileId).isEqualTo("$SHARER#SCREEN_SHARE")

        onNodeWithTag(ElementCallTestTags.tile("$SHARER#SCREEN_SHARE")).performTouchInput { swipeRight() }
        swipeSettled(scheduler)
        assertWithMessage("shown after the swipe").that(hooks.spotlightTileId).isEqualTo("$LATE_SHARER#SCREEN_SHARE")
        val asked = session.call.videoConstraints.lastOrNull { it.first == late }?.second
        assertWithMessage("last constraints for the late share, sent ${session.call.videoConstraints}").that(asked?.isVisible == true).isTrue()

        onNodeWithTag(ElementCallTestTags.tile("$LATE_SHARER#SCREEN_SHARE")).performTouchInput { swipeLeft() }
        swipeSettled(scheduler)
        val first = session.call.videoConstraints.lastOrNull { it.first == MatrixRtcStreamRef(SHARER, MatrixRtcStreamKind.SCREEN_SHARE) }?.second
        assertWithMessage("the first share, back").that(first?.isVisible == true).isTrue()
    }

    /** The pager's fling runs on the frame clock: frames are advanced until it settles. */
    private fun AndroidComposeUiTest<ComponentActivity>.swipeSettled(scheduler: TestCoroutineScheduler) {
        repeat(SWIPE_FRAMES) {
            mainClock.advanceTimeByFrame()
            scheduler.runCurrent()
            waitForIdle()
        }
        settle(scheduler)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.settle(scheduler: TestCoroutineScheduler) {
        repeat(3) {
            scheduler.runCurrent()
            waitForIdle()
            mainClock.advanceTimeByFrame()
        }
        scheduler.runCurrent()
        waitForIdle()
    }

    private companion object {
        const val SWIPE_FRAMES = 120
        const val SHARER = "@member2:example.org:SHARER"
        const val OTHER = "@bob:example.org:OTHER"
        const val LATE_SHARER = "@member5:example.org:LATE"
    }
}
