/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl

import android.content.Intent
import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallOptions
import io.element.android.call.api.ElementCallRoomContext
import io.element.android.call.api.analytics.NoOpElementCallAnalytics
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcCallStatus
import io.element.android.call.api.rtc.MatrixRtcScreenCaptureToken
import io.element.android.call.api.rtc.MatrixRtcTileId
import io.element.android.call.api.rtc.MatrixRtcTileKind
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.A_USER_ID
import io.element.android.call.test.FakeElementCallLifecycleListener
import io.element.android.call.test.FakeElementCallPreferencesStore
import io.element.android.call.test.FakeElementCallRoomContextProvider
import io.element.android.call.test.FakeMatrixRtcClient
import io.element.android.call.test.FakeMatrixRtcMediaSession
import io.element.android.call.test.aRoster
import io.element.android.call.test.aTile
import io.element.android.call.test.audio.FakeAudioFocus
import io.element.android.call.test.audio.FakeCallAudioDeviceController
import io.element.android.call.tests.testutils.WarmUpRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Low bandwidth mode in the controller (feature-hq 055): the camera, the share, the roster and the session's switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class LowBandwidthModeTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `turning on pauses video at the session, turns the camera off and stops the share`() = runTest {
        val platform = FakeElementCallPlatform()
        val (controller, session) = aConnectedCall(platform = platform, isScreenSharingEnabled = true, withCamera = true)
        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()
        platform.startForegroundServiceProjecting.clear()

        controller.setLowBandwidthMode(true)
        runCurrent()

        assertThat(controller.state.value?.isLowBandwidthMode).isTrue()
        assertThat(session.lowBandwidthCalls).containsExactly(true)
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        assertThat(controller.state.value?.isScreenSharing).isFalse()
        assertThat(platform.startForegroundServiceProjecting).containsExactly(false)
    }

    @Test
    fun `turning off restores a camera that was on and leaves the share stopped`() = runTest {
        val (controller, session) = aConnectedCall(isScreenSharingEnabled = true, withCamera = true)
        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()
        controller.setLowBandwidthMode(true)
        runCurrent()

        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(controller.state.value?.isLowBandwidthMode).isFalse()
        assertThat(session.lowBandwidthCalls).containsExactly(true, false).inOrder()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
        assertThat(session.cameraEnabledCalls).containsExactly(true, false, true).inOrder()
        assertThat(session.screenShareCalls.map { it.first }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `turning off leaves a camera that was off off`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = false)
        val before = session.cameraEnabledCalls.size

        controller.setLowBandwidthMode(true)
        runCurrent()
        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(session.cameraEnabledCalls.drop(before).filter { it }).isEmpty()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    @Test
    fun `a camera that failed to start is saved as off`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = false)
        session.failsToStartCamera = true
        controller.setCameraEnabled(true)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        session.failsToStartCamera = false

        controller.setLowBandwidthMode(true)
        runCurrent()
        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    @Test
    fun `the host cannot turn the camera on during the mode, and turning it off sticks`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = true)
        controller.setLowBandwidthMode(true)
        runCurrent()

        controller.setCameraEnabled(true)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setCameraEnabled(false)
        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        assertThat(session.cameraEnabledCalls).containsExactly(true, false).inOrder()
    }

    @Test
    fun `no screen share starts during the mode`() = runTest {
        val (controller, session) = aConnectedCall(isScreenSharingEnabled = true)
        controller.setLowBandwidthMode(true)
        runCurrent()

        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()

        assertThat(session.screenShareCalls).isEmpty()
    }

    @Test
    fun `remote cameras are drawn off, shares kept, and the call counts no video`() = runTest {
        val (controller, session) = aConnectedCall()
        session.tiles.value = aRoster(
            aTile("bob"),
            aTile("bob", MatrixRtcTileKind.SCREEN_SHARE),
            aTile("carol"),
        )
        runCurrent()
        assertThat(controller.state.value?.hasVideo).isTrue()

        controller.setLowBandwidthMode(true)
        runCurrent()

        val roster = controller.state.value!!.roster
        assertThat(roster.order.map { it.id }).containsExactly(
            MatrixRtcTileId("bob", MatrixRtcTileKind.PERSON),
            MatrixRtcTileId("bob", MatrixRtcTileKind.SCREEN_SHARE),
            MatrixRtcTileId("carol", MatrixRtcTileKind.PERSON),
        ).inOrder()
        assertThat(roster.detail.values.filter { it.hasVideo }.map { it.id.kind }).containsExactly(MatrixRtcTileKind.SCREEN_SHARE)
        assertThat(controller.state.value?.hasVideo).isFalse()

        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(controller.state.value!!.roster.detail.values.all { it.hasVideo }).isTrue()
    }

    @Test
    fun `a roster pushed during the mode is masked too`() = runTest {
        val (controller, session) = aConnectedCall()
        controller.setLowBandwidthMode(true)
        runCurrent()

        session.tiles.value = aRoster(aTile("dave"))
        runCurrent()

        assertThat(controller.state.value!!.roster.detail.values.single().hasVideo).isFalse()
    }

    @Test
    fun `turned on while joining, the call connects with the camera off and the session already switched`() = runTest {
        val joinGate = CompletableDeferred<Unit>()
        val rtcClient = FakeMatrixRtcClient(joinGate = joinGate)
        val controller = createController(rtcClient = rtcClient, isAudioCall = false)
        controller.setCameraPermissionGranted(true)
        controller.setMicrophonePermissionGranted(true)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()

        controller.setLowBandwidthMode(true)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        joinGate.complete(Unit)
        runCurrent()

        val session = rtcClient.lastCall?.lastMediaSession!!
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        assertThat(session.lowBandwidthCalls).containsExactly(true)
        assertThat(session.cameraEnabledCalls).isEmpty()

        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(session.cameraEnabledCalls).containsExactly(true)
    }

    @Test
    fun `turned off while reconnecting, the camera comes back on the same session`() = runTest {
        val rtcClient = FakeMatrixRtcClient()
        val (controller, session) = aConnectedCall(rtcClient = rtcClient, withCamera = true)
        controller.setLowBandwidthMode(true)
        runCurrent()
        rtcClient.lastCall!!.status.value = MatrixRtcCallStatus.Connecting
        runCurrent()
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.ConnectingMedia)

        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(session.lowBandwidthCalls).containsExactly(true, false).inOrder()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
        assertThat(rtcClient.lastCall!!.lastMediaSession).isSameInstanceAs(session)
    }

    @Test
    fun `a camera grant during the mode starts nothing until it ends`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = false, grantsCamera = false)
        controller.setLowBandwidthMode(true)
        runCurrent()

        controller.setCameraPermissionGranted(true)
        runCurrent()
        assertThat(session.cameraEnabledCalls).doesNotContain(true)

        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(session.cameraEnabledCalls.last()).isTrue()
    }

    @Test
    fun `a voice intent settled during the mode leaves the camera off after it`() = runTest {
        val joinGate = CompletableDeferred<Unit>()
        val rtcClient = FakeMatrixRtcClient(joinGate = joinGate)
        val controller = createController(rtcClient = rtcClient, isAudioCall = true)
        controller.setLowBandwidthMode(true)
        controller.setMicrophonePermissionGranted(true)
        runCurrent()
        joinGate.complete(Unit)
        runCurrent()

        controller.setLowBandwidthMode(false)
        runCurrent()

        assertThat(rtcClient.lastCall?.lastMediaSession?.cameraEnabledCalls).isEmpty()
    }

    @Test
    fun `every call starts with the mode off`() = runTest {
        val (controller, _) = aConnectedCall()
        controller.setLowBandwidthMode(true)
        runCurrent()
        controller.hangUp()
        runCurrent()

        controller.startCall(aCallData(isAudioCall = true))
        runCurrent()

        assertThat(controller.state.value?.isLowBandwidthMode).isFalse()
    }

    @Test
    fun `the mode needs no developer mode`() = runTest {
        val (controller, _) = aConnectedCall(isDeveloperModeEnabled = false)

        controller.setLowBandwidthMode(true)
        runCurrent()

        assertThat(controller.state.value?.isLowBandwidthMode).isTrue()
    }

    private fun TestScope.aConnectedCall(
        rtcClient: FakeMatrixRtcClient = FakeMatrixRtcClient(),
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        isScreenSharingEnabled: Boolean = false,
        isDeveloperModeEnabled: Boolean = true,
        withCamera: Boolean = false,
        grantsCamera: Boolean = true,
    ): Pair<DefaultElementCallController, FakeMatrixRtcMediaSession> {
        val controller = createController(
            rtcClient = rtcClient,
            platform = platform,
            isScreenSharingEnabled = isScreenSharingEnabled,
            isDeveloperModeEnabled = isDeveloperModeEnabled,
        )
        controller.setMicrophonePermissionGranted(true)
        runCurrent()
        if (grantsCamera) {
            controller.setCameraPermissionGranted(true)
            runCurrent()
            if (!withCamera) controller.setCameraEnabled(false)
            runCurrent()
        }
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        return controller to rtcClient.lastCall?.lastMediaSession!!
    }

    private fun aCallData(isAudioCall: Boolean) = ElementCallData(
        roomId = A_ROOM_ID,
        intent = if (isAudioCall) MatrixRtcCallIntent.AUDIO else MatrixRtcCallIntent.VIDEO,
        isStartingCall = true,
        isDm = false,
        skipsLobby = true,
    )

    private fun TestScope.createController(
        rtcClient: FakeMatrixRtcClient = FakeMatrixRtcClient(),
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        isAudioCall: Boolean = true,
        isScreenSharingEnabled: Boolean = false,
        isDeveloperModeEnabled: Boolean = true,
    ): DefaultElementCallController {
        val controller = DefaultElementCallController(
            scope = backgroundScope,
            platform = platform,
            rtcClient = rtcClient,
            audioDeviceController = FakeCallAudioDeviceController(),
            audioFocus = FakeAudioFocus(requestAudioFocusResult = {}, releaseAudioFocusResult = {}),
            lifecycleListener = FakeElementCallLifecycleListener(),
            roomContextProvider = FakeElementCallRoomContextProvider(
                roomContext = ElementCallRoomContext(displayName = "A room", isDm = false, members = emptyMap()),
            ),
            options = ElementCallOptions(isScreenSharingEnabled = isScreenSharingEnabled, isDeveloperModeEnabled = isDeveloperModeEnabled),
            preferencesStore = FakeElementCallPreferencesStore(),
            analytics = NoOpElementCallAnalytics,
            ownUserId = A_USER_ID,
        )
        controller.startCall(aCallData(isAudioCall))
        runCurrent()
        return controller
    }
}
