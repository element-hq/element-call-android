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
import io.element.android.call.api.ElementCallEndReason
import io.element.android.call.api.ElementCallOptions
import io.element.android.call.api.ElementCallRoomContext
import io.element.android.call.api.analytics.NoOpElementCallAnalytics
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcCallStatus
import io.element.android.call.api.rtc.MatrixRtcMediaPhase
import io.element.android.call.api.rtc.MatrixRtcRingPhase
import io.element.android.call.api.rtc.MatrixRtcScreenCaptureToken
import io.element.android.call.api.rtc.id.UserId
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.A_USER_ID
import io.element.android.call.test.FakeElementCallLifecycleListener
import io.element.android.call.test.FakeElementCallPreferencesStore
import io.element.android.call.test.FakeElementCallRoomContextProvider
import io.element.android.call.test.FakeMatrixRtcCall
import io.element.android.call.test.FakeMatrixRtcClient
import io.element.android.call.test.FakeMatrixRtcMediaSession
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

/** A call on hold, as the system holds it while the user is on another one: silent both ways, no video of ours, still joined. */
@OptIn(ExperimentalCoroutinesApi::class)
class OnHoldTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `on hold nothing is heard, said or shown, and the call stays joined`() = runTest {
        val platform = FakeElementCallPlatform()
        val (controller, session) = aConnectedCall(platform = platform, isScreenSharingEnabled = true, withCamera = true)
        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()
        platform.startForegroundServiceProjecting.clear()

        controller.setOnHold(true)
        runCurrent()

        val held = controller.state.value!!
        assertThat(held.isOnHold).isTrue()
        assertThat(held.connection).isEqualTo(ElementCallConnection.Connected)
        assertThat(held.isMicrophoneMuted).isTrue()
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(held.isCameraEnabled).isFalse()
        assertThat(held.isScreenSharing).isFalse()
        assertThat(platform.startForegroundServiceProjecting).containsExactly(false)
        assertThat(session.audioPlaybackPausedCalls).containsExactly(true)
        assertThat(platform.soundEffectRenderers.single().isSilent).isTrue()
    }

    @Test
    fun `off hold the microphone and the camera come back as they were, the share does not`() = runTest {
        val platform = FakeElementCallPlatform()
        val (controller, session) = aConnectedCall(platform = platform, isScreenSharingEnabled = true, withCamera = true)
        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()
        controller.setOnHold(true)
        runCurrent()

        controller.setOnHold(false)
        runCurrent()

        val resumed = controller.state.value!!
        assertThat(resumed.isOnHold).isFalse()
        assertThat(resumed.isMicrophoneMuted).isFalse()
        assertThat(resumed.isCameraEnabled).isTrue()
        assertThat(resumed.isScreenSharing).isFalse()
        assertThat(session.audioPlaybackPausedCalls).containsExactly(true, false).inOrder()
        assertThat(platform.soundEffectRenderers.single().isSilent).isFalse()
    }

    @Test
    fun `a muted microphone and a camera that was off stay so after a hold`() = runTest {
        val (controller, session) = aConnectedCall()
        controller.setMicrophoneMuted(true)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()
        controller.setOnHold(false)
        runCurrent()

        assertThat(controller.state.value?.isMicrophoneMuted).isTrue()
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    /** Telecom can report the same state twice, and a host may both be told and ask. */
    @Test
    fun `a hold reported twice still restores the microphone, and an end without a hold changes nothing`() = runTest {
        val (controller, session) = aConnectedCall()

        controller.setOnHold(true)
        runCurrent()
        controller.setOnHold(true)
        runCurrent()
        controller.setOnHold(false)
        runCurrent()
        assertThat(session.isMicrophoneMuted.value).isFalse()

        controller.setMicrophoneMuted(true)
        controller.setOnHold(false)
        runCurrent()
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(session.audioPlaybackPausedCalls).containsExactly(true, false).inOrder()
    }

    @Test
    fun `the last of a quick hold and release wins`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = true)

        controller.setOnHold(true)
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isOnHold).isFalse()
        assertThat(session.isMicrophoneMuted.value).isFalse()

        controller.setOnHold(true)
        controller.setOnHold(false)
        controller.setOnHold(true)
        runCurrent()
        assertThat(controller.state.value?.isOnHold).isTrue()
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    /** The notification's Unmute, a headset's button and the call screen all end up here. */
    @Test
    fun `nothing turns the microphone, the camera or a share on during a hold, and turning them off sticks`() = runTest {
        val (controller, session) = aConnectedCall(isScreenSharingEnabled = true, withCamera = true)
        controller.setOnHold(true)
        runCurrent()

        controller.setMicrophoneMuted(false)
        controller.setCameraEnabled(true)
        controller.setScreenShareEnabled(MatrixRtcScreenCaptureToken(Intent()))
        runCurrent()
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        assertThat(session.screenShareCalls).isEmpty()

        controller.setMicrophoneMuted(true)
        controller.setCameraEnabled(false)
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isMicrophoneMuted).isTrue()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    @Test
    fun `a hold asked for while joining applies once connected`() = runTest {
        val joinGate = CompletableDeferred<Unit>()
        val rtcClient = FakeMatrixRtcClient(joinGate = joinGate)
        val platform = FakeElementCallPlatform()
        val controller = createController(rtcClient = rtcClient, platform = platform, isAudioCall = false)
        controller.setCameraPermissionGranted(true)
        controller.setMicrophonePermissionGranted(true)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()
        joinGate.complete(Unit)
        runCurrent()

        val session = rtcClient.lastCall?.lastMediaSession!!
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        assertThat(controller.state.value?.isOnHold).isTrue()
        assertThat(session.audioPlaybackPausedCalls).containsExactly(true)
        assertThat(session.publishMicrophoneCalls).containsExactly(true)
        assertThat(session.cameraEnabledCalls).isEmpty()
        assertThat(platform.soundEffectRenderers.single().isSilent).isTrue()

        controller.setOnHold(false)
        runCurrent()
        assertThat(session.audioPlaybackPausedCalls).containsExactly(true, false).inOrder()
        assertThat(session.isMicrophoneMuted.value).isFalse()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
    }

    @Test
    fun `a hold that comes while the microphone is being published mutes it`() = runTest {
        val publishGate = CompletableDeferred<Unit>()
        val call = FakeMatrixRtcCall(A_ROOM_ID, "m.call#room")
        call.newMediaSession = { FakeMatrixRtcMediaSession().apply { publishMicrophoneGate = publishGate } }
        val controller = createController(rtcClient = FakeMatrixRtcClient(joinResult = { Result.success(call) }))
        controller.setMicrophonePermissionGranted(true)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()
        publishGate.complete(Unit)
        runCurrent()

        val session = call.lastMediaSession!!
        assertThat(session.publishMicrophoneCalls).containsExactly(false)
        assertThat(session.isMicrophoneMuted.value).isTrue()
        assertThat(controller.state.value?.isMicrophoneMuted).isTrue()
    }

    @Test
    fun `a hold that comes while the camera opens turns it off once it is on`() = runTest {
        val (controller, session) = aConnectedCall()
        val cameraGate = CompletableDeferred<Unit>()
        session.cameraStartGate = cameraGate
        controller.setCameraEnabled(true)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()
        cameraGate.complete(Unit)
        runCurrent()

        assertThat(session.isCameraEnabled.value).isFalse()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
    }

    @Test
    fun `a second hold while the first one's camera comes back keeps it for the end`() = runTest {
        val (controller, session) = aConnectedCall(withCamera = true)
        controller.setOnHold(true)
        runCurrent()
        val cameraGate = CompletableDeferred<Unit>()
        session.cameraStartGate = cameraGate
        controller.setOnHold(false)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()
        // Not behind the camera: the microphone is off at once.
        assertThat(session.isMicrophoneMuted.value).isTrue()
        cameraGate.complete(Unit)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()

        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
    }

    @Test
    fun `the camera comes back only when neither a hold nor Low bandwidth mode keeps it off`() = runTest {
        val (controller, _) = aConnectedCall(withCamera = true)

        controller.setLowBandwidthMode(true)
        runCurrent()
        controller.setOnHold(true)
        runCurrent()
        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()

        controller.setOnHold(true)
        runCurrent()
        controller.setLowBandwidthMode(true)
        runCurrent()
        controller.setOnHold(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isFalse()
        controller.setLowBandwidthMode(false)
        runCurrent()
        assertThat(controller.state.value?.isCameraEnabled).isTrue()
    }

    @Test
    fun `a DM call nobody has answered is ended by a hold, so it stops ringing`() = runTest {
        val call = FakeMatrixRtcCall(A_ROOM_ID, "m.call#room")
        call.status.value = MatrixRtcCallStatus.Calling(
            callee = UserId("@callee:example.org"),
            ring = MatrixRtcRingPhase.Ringing(sentAtMs = 0L, lifetimeMs = 90_000L),
            media = MatrixRtcMediaPhase.Connected(degraded = false),
        )
        val lifecycleListener = FakeElementCallLifecycleListener()
        val controller = createController(
            rtcClient = FakeMatrixRtcClient(joinResult = { Result.success(call) }),
            lifecycleListener = lifecycleListener,
            isDm = true,
        )
        controller.setMicrophonePermissionGranted(true)
        runCurrent()

        controller.setOnHold(true)
        runCurrent()

        assertThat(controller.state.value).isNull()
        assertThat(call.leaveCount).isEqualTo(1)
        assertThat(lifecycleListener.endReasons).containsExactly(ElementCallEndReason.LEFT)
    }

    @Test
    fun `a DM call put on hold before it has rung never rings`() = runTest {
        val rtcClient = FakeMatrixRtcClient()
        val controller = createController(rtcClient = rtcClient, isDm = true)

        controller.setOnHold(true)
        runCurrent()

        assertThat(controller.state.value).isNull()
        assertThat(rtcClient.lastRoom?.joinCallCount ?: 0).isEqualTo(0)
    }

    @Test
    fun `a DM call we answer, and one that was answered, are held rather than ended`() = runTest {
        val answering = createController(isDm = true, isStartingCall = false)
        answering.setOnHold(true)
        runCurrent()
        assertThat(answering.state.value?.isOnHold).isTrue()

        val answered = createController(isDm = true)
        answered.setMicrophonePermissionGranted(true)
        runCurrent()
        assertThat(answered.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        answered.setOnHold(true)
        runCurrent()
        assertThat(answered.state.value?.isOnHold).isTrue()
    }

    @Test
    fun `every call starts off hold`() = runTest {
        val (controller, _) = aConnectedCall()
        controller.setOnHold(true)
        runCurrent()
        controller.hangUp()
        runCurrent()

        controller.setOnHold(true)
        controller.startCall(aCallData())
        controller.setMicrophonePermissionGranted(true)
        runCurrent()

        assertThat(controller.state.value?.isOnHold).isFalse()
        assertThat(controller.state.value?.isMicrophoneMuted).isFalse()
    }

    private fun TestScope.aConnectedCall(
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        isScreenSharingEnabled: Boolean = false,
        withCamera: Boolean = false,
    ): Pair<DefaultElementCallController, FakeMatrixRtcMediaSession> {
        val rtcClient = FakeMatrixRtcClient()
        val controller = createController(rtcClient = rtcClient, platform = platform, isScreenSharingEnabled = isScreenSharingEnabled)
        controller.setMicrophonePermissionGranted(true)
        runCurrent()
        // In a running call a grant turns the camera on.
        controller.setCameraPermissionGranted(true)
        runCurrent()
        if (!withCamera) controller.setCameraEnabled(false)
        runCurrent()
        assertThat(controller.state.value?.connection).isEqualTo(ElementCallConnection.Connected)
        assertThat(controller.state.value?.isCameraEnabled).isEqualTo(withCamera)
        return controller to rtcClient.lastCall?.lastMediaSession!!
    }

    private fun aCallData(isAudioCall: Boolean = true, isDm: Boolean = false, isStartingCall: Boolean = true) = ElementCallData(
        roomId = A_ROOM_ID,
        intent = if (isAudioCall) MatrixRtcCallIntent.AUDIO else MatrixRtcCallIntent.VIDEO,
        isStartingCall = isStartingCall,
        isDm = isDm,
        skipsLobby = true,
    )

    private fun TestScope.createController(
        rtcClient: FakeMatrixRtcClient = FakeMatrixRtcClient(),
        platform: FakeElementCallPlatform = FakeElementCallPlatform(),
        lifecycleListener: FakeElementCallLifecycleListener = FakeElementCallLifecycleListener(),
        isAudioCall: Boolean = true,
        isDm: Boolean = false,
        isStartingCall: Boolean = true,
        isScreenSharingEnabled: Boolean = false,
    ): DefaultElementCallController {
        val controller = DefaultElementCallController(
            scope = backgroundScope,
            platform = platform,
            rtcClient = rtcClient,
            audioDeviceController = FakeCallAudioDeviceController(),
            audioFocus = FakeAudioFocus(requestAudioFocusResult = {}, releaseAudioFocusResult = {}),
            lifecycleListener = lifecycleListener,
            roomContextProvider = FakeElementCallRoomContextProvider(
                roomContext = ElementCallRoomContext(displayName = "A room", isDm = isDm, members = emptyMap()),
            ),
            options = ElementCallOptions(isScreenSharingEnabled = isScreenSharingEnabled),
            preferencesStore = FakeElementCallPreferencesStore(),
            analytics = NoOpElementCallAnalytics,
            ownUserId = A_USER_ID,
        )
        controller.startCall(aCallData(isAudioCall, isDm, isStartingCall))
        runCurrent()
        return controller
    }
}
