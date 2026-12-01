/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl.services

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallData
import io.element.android.call.api.ElementCallSnapshot
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.test.A_ROOM_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ElementCallForegroundServiceTest {
    @Test
    fun `muting and unmuting re-post the notification`() = runTest {
        val state = MutableStateFlow<ElementCallSnapshot?>(aCall())

        state.notificationContentChanges().test {
            state.value = aCall(isMicrophoneMuted = true)
            assertThat(awaitItem()).isEqualTo(NotificationContent(roomName = A_ROOM_NAME, isMuted = true, isCalling = false, connectedAtElapsedMs = null))
            state.value = aCall(isMicrophoneMuted = false)
            assertThat(awaitItem()).isEqualTo(NotificationContent(roomName = A_ROOM_NAME, isMuted = false, isCalling = false, connectedAtElapsedMs = null))
        }
    }

    @Test
    fun `a room name change re-posts the notification`() = runTest {
        val state = MutableStateFlow<ElementCallSnapshot?>(aCall(roomName = null))

        state.notificationContentChanges().test {
            state.value = aCall()
            assertThat(awaitItem()).isEqualTo(NotificationContent(roomName = A_ROOM_NAME, isMuted = false, isCalling = false, connectedAtElapsedMs = null))
        }
    }

    @Test
    fun `changes the notification does not show are ignored`() = runTest {
        val state = MutableStateFlow<ElementCallSnapshot?>(aCall(connection = ElementCallConnection.Joining))

        state.notificationContentChanges().test {
            state.value = aCall(connection = ElementCallConnection.Connected)
            state.value = null
            expectNoEvents()
        }
    }

    /** 030 R31: "Calling…" until pickup, then a duration from it. */
    @Test
    fun `a ringing DM call says it is calling, then counts from pickup`() = runTest {
        val state = MutableStateFlow<ElementCallSnapshot?>(aCall(connection = ElementCallConnection.Joining))

        state.notificationContentChanges().test {
            state.value = aCall(connection = ElementCallConnection.Calling(callee = null, isRinging = false))
            assertThat(awaitItem().isCalling).isTrue()
            state.value = aCall(connection = ElementCallConnection.Connected).copy(connectedAtElapsedMs = 1_234L)
            assertThat(awaitItem()).isEqualTo(NotificationContent(roomName = A_ROOM_NAME, isMuted = false, isCalling = false, connectedAtElapsedMs = 1_234L))
        }
    }

    /** element-x-android#8185: the system refuses a CallStyle post when no foreground service owns its id. */
    @Test
    fun `a refused notification update does not crash and says so`() {
        val isPosted = postUnlessRefused {
            throw IllegalArgumentException("CallStyle notifications must be for a foreground service")
        }

        assertThat(isPosted).isFalse()
    }

    @Test
    fun `an accepted notification update says so`() {
        assertThat(postUnlessRefused {}).isTrue()
    }

    private fun aCall(
        roomName: String? = A_ROOM_NAME,
        isMicrophoneMuted: Boolean = false,
        connection: ElementCallConnection = ElementCallConnection.Connected,
    ) = ElementCallSnapshot(
        callData = ElementCallData(roomId = A_ROOM_ID, intent = MatrixRtcCallIntent.VIDEO, isStartingCall = true, isDm = false, skipsLobby = true),
        connection = connection,
        roomName = roomName,
        isMicrophoneMuted = isMicrophoneMuted,
    )
}

private const val A_ROOM_NAME = "Design"
