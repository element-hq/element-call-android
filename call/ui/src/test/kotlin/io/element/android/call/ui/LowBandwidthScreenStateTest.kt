/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.ui

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallSnapshot
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.FakeElementCallController
import io.element.android.call.test.aTile
import io.element.android.call.tests.testutils.WarmUpRule
import io.element.android.call.tests.testutils.consumeItemsUntilPredicate
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** What the screen makes of Low bandwidth mode (feature-hq 055), over [FakeElementCallController]. */
class LowBandwidthScreenStateTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `turning the mode on from the sheet closes it and reaches the controller, and the banner shows`() = runTest {
        val controller = FakeElementCallController(initialState = aGroupSnapshot(isLowBandwidthMode = false))
        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNullNavigator()) }.test {
            awaitItem().eventSink(ElementCallScreenEvent.Present(ElementCallSheet.MORE))
            val withSheet = consumeItemsUntilPredicate { it.presentedSheet == ElementCallSheet.MORE }.last()
            withSheet.eventSink(ElementCallScreenEvent.SetLowBandwidthMode(enabled = true))
            assertThat(consumeItemsUntilPredicate { it.presentedSheet == null }.last().presentedSheet).isNull()
            assertThat(controller.lowBandwidthModeCalls).containsExactly(true)

            controller.state.value = aGroupSnapshot(isLowBandwidthMode = true)
            val inMode = consumeItemsUntilPredicate { it.isLowBandwidthMode }.last()
            assertThat(inMode.showsLowBandwidthBanner).isTrue()
            inMode.eventSink(ElementCallScreenEvent.SetLowBandwidthMode(enabled = false))
            assertThat(controller.lowBandwidthModeCalls).containsExactly(true, false).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `in the mode the camera and starting a share explain themselves instead of acting`() = runTest {
        var cameraRequests = 0
        var captureRequests = 0
        val navigator = object : ElementCallNavigator by aNullNavigator() {
            override fun requestCameraPermission() {
                cameraRequests++
            }

            override fun requestScreenCapture() {
                captureRequests++
            }
        }
        val controller = FakeElementCallController(initialState = aGroupSnapshot(isLowBandwidthMode = true))
        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, navigator) }.test {
            val state = awaitItem()
            state.eventSink(ElementCallScreenEvent.ToggleCamera)
            state.eventSink(ElementCallScreenEvent.ToggleScreenShare)
            assertThat(controller.cameraEnabledCalls).isEmpty()
            assertThat(cameraRequests).isEqualTo(0)
            assertThat(captureRequests).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Composables keep the sink through `rememberUpdatedState`, which keeps the first of a run of equal ones. */
    @Test
    fun `a sink kept from an earlier state acts on the latest snapshot`() = runTest {
        val controller = FakeElementCallController(initialState = aGroupSnapshot(isLowBandwidthMode = false))
        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNullNavigator()) }.test {
            val keptSink = awaitItem().eventSink
            controller.state.value = aGroupSnapshot(isLowBandwidthMode = true)
            consumeItemsUntilPredicate { it.isLowBandwidthMode }
            keptSink(ElementCallScreenEvent.ToggleCamera)
            assertThat(controller.cameraEnabledCalls).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the banner steps aside for a sheet`() = runTest {
        val controller = FakeElementCallController(initialState = aGroupSnapshot(isLowBandwidthMode = true))
        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNullNavigator()) }.test {
            awaitItem().eventSink(ElementCallScreenEvent.Present(ElementCallSheet.MORE))
            assertThat(consumeItemsUntilPredicate { it.presentedSheet != null }.last().showsLowBandwidthBanner).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun aGroupSnapshot(isLowBandwidthMode: Boolean) = ElementCallSnapshot(
        callData = ElementCallData(roomId = A_ROOM_ID, intent = MatrixRtcCallIntent.VIDEO, isStartingCall = true, isDm = false, skipsLobby = true),
        connection = ElementCallConnection.Connected,
        isMicrophonePermissionGranted = true,
        isCameraPermissionGranted = true,
        isLowBandwidthMode = isLowBandwidthMode,
        roster = listOf(aTile(A_REMOTE_MEMBER_ID), aTile(ANOTHER_MEMBER_ID)).previewRoster(),
        ownTile = aTile(A_LOCAL_MEMBER_ID),
    )
}
