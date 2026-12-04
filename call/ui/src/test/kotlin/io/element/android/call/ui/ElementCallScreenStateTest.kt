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
import io.element.android.call.api.ElementCallFailure
import io.element.android.call.api.ElementCallRoomMember
import io.element.android.call.api.ElementCallSnapshot
import io.element.android.call.api.ElementCallVersion
import io.element.android.call.api.rtc.MatrixRtcAudioLevel
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcMembershipFormat
import io.element.android.call.api.rtc.MatrixRtcParticipant
import io.element.android.call.api.rtc.MatrixRtcReaction
import io.element.android.call.api.rtc.MatrixRtcStreamKind
import io.element.android.call.api.rtc.MatrixRtcStreamRef
import io.element.android.call.api.rtc.MatrixRtcTile
import io.element.android.call.api.rtc.MatrixRtcTileId
import io.element.android.call.api.rtc.MatrixRtcTileKind
import io.element.android.call.api.rtc.MatrixRtcTileRoster
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import io.element.android.call.api.rtc.id.UserId
import io.element.android.call.test.A_ROOM_ID
import io.element.android.call.test.A_USER_ID
import io.element.android.call.test.FakeElementCallController
import io.element.android.call.test.aCameraParticipant
import io.element.android.call.test.aSharingParticipant
import io.element.android.call.test.aTile
import io.element.android.call.test.aWindowedRoster
import io.element.android.call.test.audio.aSpeaker
import io.element.android.call.tests.testutils.WarmUpRule
import io.element.android.call.tests.testutils.consumeItemsUntilPredicate
import io.element.android.call.tests.testutils.consumeItemsUntilTimeout
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration

private const val ANOTHER_REMOTE_MEMBER_ID = "3d7f0c7c6f2a4d0b9e8a1c5b7d6e4f21"
private val A_ROOM_MEMBER = ElementCallRoomMember(userId = UserId("@bob:example.org"), displayName = "Bob", avatarUrl = null)

/**
 * What the screen makes of a snapshot, and what its events ask the controller for.
 *
 * Over [FakeElementCallController], so nothing here joins a call: the test writes the snapshot and
 * reads the state. How the snapshot comes to say what it says is `DefaultElementCallControllerTest`'s
 * business, in the impl module.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass")
class ElementCallScreenStateTest {
    @get:Rule val warmUpRule = WarmUpRule()

    @Test
    fun `no call yet reads as waiting for the microphone permission`() = runTest {
        val controller = FakeElementCallController()
        var closeCount = 0

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator(onClose = { closeCount++ })) }.test {
            val initialState = awaitItem()
            assertThat(initialState.connection).isEqualTo(ElementCallConnection.RequestingPermission)
            assertThat(initialState.isMicrophonePermissionGranted).isFalse()
            assertThat(initialState.memberCount).isEqualTo(0)
            assertThat(initialState.tiles).isEmpty()
            assertThat(initialState.libraryVersion).isEqualTo(ElementCallVersion.library)
            assertThat(initialState.coreVersion).isEqualTo(ElementCallVersion.core)
            // "Not yet" is not "over": the screen must not dismiss a call that has not started.
            assertThat(closeCount).isEqualTo(0)
        }
    }

    @Test
    fun `the call going away closes the screen, once it has existed`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())
        var closeCount = 0

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator(onClose = { closeCount++ })) }.test {
            assertThat(awaitItem().connection).isEqualTo(ElementCallConnection.Connected)

            controller.state.value = null

            consumeItemsUntilPredicate { it.connection == ElementCallConnection.RequestingPermission }
            assertThat(closeCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the snapshot is shaped into screen state`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot().copy(
                memberCount = 3,
                isMicrophoneMuted = true,
                isCameraEnabled = true,
                isFrontCamera = false,
                isCameraPermissionGranted = true,
                isScreenShareAvailable = true,
                isScreenSharing = true,
                isTileStatsVisible = true,
                audioLevels = persistentMapOf(A_REMOTE_MEMBER_ID to MatrixRtcAudioLevel(level = 0.5f, frameCount = 42)),
                roomName = "Paulina",
                isDm = true,
                connectedAtElapsedMs = 1_000L,
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()
            assertThat(state.connection).isEqualTo(ElementCallConnection.Connected)
            assertThat(state.memberCount).isEqualTo(3)
            assertThat(state.isMicrophoneMuted).isTrue()
            assertThat(state.isCameraEnabled).isTrue()
            assertThat(state.isFrontCamera).isFalse()
            assertThat(state.isCameraPermissionGranted).isTrue()
            assertThat(state.isScreenShareAvailable).isTrue()
            assertThat(state.isScreenSharing).isTrue()
            assertThat(state.isTileStatsVisible).isTrue()
            assertThat(state.audioLevels[A_REMOTE_MEMBER_ID]).isEqualTo(MatrixRtcAudioLevel(level = 0.5f, frameCount = 42))
            assertThat(state.roomName).isEqualTo("Paulina")
            assertThat(state.isDm).isTrue()
            assertThat(state.connectedAtElapsedMs).isEqualTo(1_000L)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `answers to the permission prompts reach the controller`() = runTest {
        val controller = FakeElementCallController()

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()
            state.eventSink(ElementCallScreenEvent.SetMicrophonePermissionGranted(true))
            state.eventSink(ElementCallScreenEvent.SetCameraPermissionGranted(false))

            assertThat(controller.microphonePermissionAnswers).containsExactly(true)
            assertThat(controller.cameraPermissionAnswers).containsExactly(false)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Toggles flip what the snapshot says, so the screen never has to remember a state of its own. */
    @Test
    fun `toggling the microphone and the test tone ask for the opposite of the snapshot`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot().copy(isMicrophoneMuted = true))

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()
            state.eventSink(ElementCallScreenEvent.ToggleMicrophoneMuted)
            state.eventSink(ElementCallScreenEvent.ToggleAudioTestTone)

            assertThat(controller.microphoneMutedCalls).containsExactly(false)
            assertThat(controller.audioTestToneCalls).containsExactly(true)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The camera is asked for on the tap, not up front with the microphone - so tapping without it
     * must ask and nothing more. Enabling anyway would open a camera we have no right to and fail
     * asynchronously somewhere in Camera2, with the UI already showing the camera as on.
     */
    @Test
    fun `tapping the camera without permission asks for it and starts nothing`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())
        var requestCount = 0

        moleculeFlow(RecompositionMode.Immediate) {
            rememberElementCallScreenState(controller, aNavigator(onRequestCameraPermission = { requestCount++ }))
        }.test {
            val connected = awaitItem()
            assertThat(connected.isCameraPermissionGranted).isFalse()

            connected.eventSink(ElementCallScreenEvent.ToggleCamera)

            assertThat(requestCount).isEqualTo(1)
            assertThat(controller.cameraEnabledCalls).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `tapping the camera with permission toggles it`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot().copy(isCameraPermissionGranted = true, isCameraEnabled = true),
        )
        var requestCount = 0

        moleculeFlow(RecompositionMode.Immediate) {
            rememberElementCallScreenState(controller, aNavigator(onRequestCameraPermission = { requestCount++ }))
        }.test {
            awaitItem().eventSink(ElementCallScreenEvent.ToggleCamera)

            assertThat(requestCount).isEqualTo(0)
            assertThat(controller.cameraEnabledCalls).containsExactly(false)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Composables keep the sink through `rememberUpdatedState`, which keeps the first of a run of equal ones. */
    @Test
    fun `a sink kept from an earlier state acts on the latest snapshot`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot().copy(isCameraPermissionGranted = true, isCameraEnabled = false),
        )
        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val keptSink = awaitItem().eventSink
            controller.state.value = controller.state.value?.copy(isCameraEnabled = true)
            consumeItemsUntilPredicate { it.isCameraEnabled }
            keptSink(ElementCallScreenEvent.ToggleCamera)
            assertThat(controller.cameraEnabledCalls).containsExactly(false)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `opening the app settings reaches the navigator`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())
        var openCount = 0

        moleculeFlow(RecompositionMode.Immediate) {
            rememberElementCallScreenState(controller, aNavigator(onOpenAppSettings = { openCount++ }))
        }.test {
            awaitItem().eventSink(ElementCallScreenEvent.OpenAppSettings)

            assertThat(openCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Unlike the camera there is nothing to check before sharing: the grant is spent when it is used,
     * so every share starts at the system dialog. Stopping needs no dialog and goes straight through.
     */
    @Test
    fun `sharing the screen starts at the system dialog and stopping does not`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot().copy(isScreenShareAvailable = true))
        var requestCount = 0

        moleculeFlow(RecompositionMode.Immediate) {
            rememberElementCallScreenState(controller, aNavigator(onRequestScreenCapture = { requestCount++ }))
        }.test {
            awaitItem().eventSink(ElementCallScreenEvent.ToggleScreenShare)
            assertThat(requestCount).isEqualTo(1)
            assertThat(controller.screenShareTokens).isEmpty()

            controller.state.value = aConnectedSnapshot().copy(isScreenShareAvailable = true, isScreenSharing = true)
            consumeItemsUntilPredicate { it.isScreenSharing }.last().eventSink(ElementCallScreenEvent.ToggleScreenShare)

            assertThat(requestCount).isEqualTo(1)
            assertThat(controller.screenShareTokens).containsExactly(null)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the remaining controls are forwarded as they are`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())
        val constraints = MatrixRtcVideoConstraints.live(widthPx = 320, heightPx = 240)
        var minimizeCount = 0

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator(onMinimize = { minimizeCount++ })) }.test {
            val state = awaitItem()
            state.eventSink(ElementCallScreenEvent.SwitchCamera)
            state.eventSink(ElementCallScreenEvent.SelectAudioDevice(aSpeaker()))
            state.eventSink(ElementCallScreenEvent.Minimize)
            state.eventSink(ElementCallScreenEvent.ToggleTileStats)
            state.eventSink(ElementCallScreenEvent.SetVideoConstraints(A_REMOTE_MEMBER_ID, MatrixRtcStreamKind.CAMERA, constraints))
            state.eventSink(ElementCallScreenEvent.SetComposedTiles(setOf(MatrixRtcTileId(A_REMOTE_MEMBER_ID, MatrixRtcTileKind.PERSON))))
            state.eventSink(ElementCallScreenEvent.HangUp)

            assertThat(controller.switchCameraCount).isEqualTo(1)
            assertThat(controller.selectedAudioDevices).containsExactly(aSpeaker())
            assertThat(minimizeCount).isEqualTo(1)
            assertThat(controller.toggleTileStatsCount).isEqualTo(1)
            assertThat(controller.videoConstraints).containsExactly(
                MatrixRtcStreamRef(A_REMOTE_MEMBER_ID, MatrixRtcStreamKind.CAMERA) to constraints,
            )
            assertThat(controller.composedTiles).containsExactly(setOf(MatrixRtcTileId(A_REMOTE_MEMBER_ID, MatrixRtcTileKind.PERSON)))
            assertThat(controller.hangUpCount).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * With no hero there is no spotlight and everyone is the same size in the grid (spec 003 R3):
     * the rank head is never promoted on its own.
     */
    @Test
    fun `with no hero there is no spotlight and everyone is in the grid`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.tiles).hasSize(2)
            assertThat(state.spotlightTile).isNull()
            assertThat(state.heroes).isEmpty()
            assertThat(state.gridTiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID, A_REMOTE_MEMBER_ID).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Our own tile first, then the core's order exactly as given: the core already ranked and damped
     * it, so a re-sort here would fight it (spec 003 R1).
     */
    @Test
    fun `our own tile comes first and the core's order is kept after it`() = runTest {
        val participants = listOf(
            aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
            aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
            aCameraParticipant(ANOTHER_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
        )
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = participants,
                // Not the participant order: the core put the other remote first.
                tiles = listOf(aTile(ANOTHER_REMOTE_MEMBER_ID), aTile(A_REMOTE_MEMBER_ID)),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.tiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID, ANOTHER_REMOTE_MEMBER_ID, A_REMOTE_MEMBER_ID).inOrder()
            assertThat(state.gridTiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID, ANOTHER_REMOTE_MEMBER_ID, A_REMOTE_MEMBER_ID).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The local user acts on their own tile, so a tap has to show before the core's tile catches up. */
    @Test
    fun `our own mute and camera come from the call rather than the core's tile`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false)),
            ).copy(isMicrophoneMuted = true, isCameraEnabled = false),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val own = awaitItem().tiles.single()

            assertThat(own.isLocal).isTrue()
            assertThat(own.isMuted).isTrue()
            assertThat(own.hasVideo).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A member's camera tile is the same tile whether or not they are sharing: same key, so the same
     * composable and the same renderer carry on while their screen comes and goes.
     */
    @Test
    fun `a camera tile keeps its identity when a share starts and stops`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(tiles = listOf(aTile(A_REMOTE_MEMBER_ID))),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val before = awaitItem().tiles.single().tileId

            controller.state.value = controller.state.value?.copy(
                roster = listOf(aTile(A_REMOTE_MEMBER_ID, MatrixRtcTileKind.SCREEN_SHARE), aTile(A_REMOTE_MEMBER_ID)).previewRoster(),
            )
            val sharing = consumeItemsUntilPredicate { it.tiles.size == 2 }.last()
            assertThat(sharing.tiles.single { !it.isScreenShare }.tileId).isEqualTo(before)

            controller.state.value = controller.state.value?.copy(roster = listOf(aTile(A_REMOTE_MEMBER_ID)).previewRoster())
            val after = consumeItemsUntilPredicate { it.tiles.size == 1 }.last()
            assertThat(after.tiles.single().tileId).isEqualTo(before)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Alone in a call, there is nobody to spotlight - and we must not spotlight ourselves, which
     * would draw us both above and inside the strip.
     */
    @Test
    fun `a call with nobody else in it has no spotlight`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false)),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.spotlightTile).isNull()
            assertThat(state.gridTiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Which members get a tile, and the rule that decides it. A muted camera track still exists on
     * the roster, so keying off the stream's presence alone would leave a frozen tile after someone
     * turns their camera off - and would open a video stream to decode frames nobody is sending.
     */
    @Test
    fun `only members publishing an unmuted camera get video`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = true),
                    aRemoteParticipant().copy(memberId = A_STALE_MEMBER_ID),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            // The unmuted camera only: not the muted one, and not the audio-only member.
            assertThat(state.videoFrames.keys).containsExactly(OWN_CAMERA_TILE_ID)
            // Ours is the camera's own flow, never a stream of the call (045 R49).
            assertThat(controller.videoFramesRequests).isEmpty()
            assertThat(state.videoFrames[OWN_CAMERA_TILE_ID]).isSameInstanceAs(controller.ownCameraFrames)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A member sharing their screen is two tiles with two independent video streams, and the two must
     * not collide.
     *
     * Keyed by member id alone - which is how this worked before screen share existed - the person and
     * their screen share one key, so Compose reuses one composable for both and the second stream to
     * be asked for silently gets the first one's frames. The same collision on the RTC side is what
     * crashed the core inside `VideoSinkWrapper::on_frame`.
     */
    @Test
    fun `a member sharing their screen gets a tile and a stream for each`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(participants = listOf(aSharingParticipant(A_REMOTE_MEMBER_ID))),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            // Two tiles, two distinct keys, two frame streams.
            assertThat(state.tiles.map { it.tileId })
                .containsExactly(A_REMOTE_MEMBER_ID, "$A_REMOTE_MEMBER_ID#SCREEN_SHARE")
            assertThat(state.videoFrames.keys)
                .containsExactly(A_REMOTE_MEMBER_ID, "$A_REMOTE_MEMBER_ID#SCREEN_SHARE")
            assertThat(controller.videoFramesRequests.map { it.kind }.distinct())
                .containsExactly(MatrixRtcStreamKind.CAMERA, MatrixRtcStreamKind.SCREEN_SHARE)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A shared screen is a hero and takes the spotlight; the person sharing it stays in the grid
     * like anyone else (spec 003 R9, R17, R18).
     */
    @Test
    fun `a shared screen takes the spotlight and its owner stays in the grid`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aSharingParticipant(A_REMOTE_MEMBER_ID),
                    aCameraParticipant(ANOTHER_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.spotlightTile?.isScreenShare).isTrue()
            assertThat(state.spotlightTile?.tileId).isEqualTo("$A_REMOTE_MEMBER_ID#SCREEN_SHARE")
            assertThat(state.heroes).containsExactly("$A_REMOTE_MEMBER_ID#SCREEN_SHARE")
            // The sharer is still shown - only their screen was promoted, not them.
            assertThat(state.gridTiles.map { it.tileId }).containsExactly(A_REMOTE_MEMBER_ID, ANOTHER_REMOTE_MEMBER_ID)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Our own screen is published but never drawn: nobody needs to be shown their own screen. The core
     * makes no tile for it; this pins that the own tile we build is only ever our camera.
     */
    @Test
    fun `our own screen share does not become a tile`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(participants = listOf(aSharingParticipant(A_LOCAL_MEMBER_ID, isLocal = true))),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.tiles.map { it.tileId }).containsExactly(OWN_CAMERA_TILE_ID)
            assertThat(state.videoFrames.keys).doesNotContain("$A_LOCAL_MEMBER_ID#SCREEN_SHARE")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Names and faces come from the room, and a member the room has not described yet still gets a tile. */
    @Test
    fun `tiles are joined onto the room members when the room knows them`() = runTest {
        val remote = aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false, userId = A_ROOM_MEMBER.userId)
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    remote,
                ),
            ).copy(roomMembers = persistentMapOf(A_ROOM_MEMBER.userId to A_ROOM_MEMBER)),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.tiles.single { it.memberId == A_REMOTE_MEMBER_ID }.roomMember).isEqualTo(A_ROOM_MEMBER)
            assertThat(state.tiles.single { it.memberId == A_LOCAL_MEMBER_ID }.roomMember).isNull()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * Compose keys the tile's collection on the flow, so a fresh instance per composition would
     * reopen the video stream - and the core would restart decoding - on every recomposition.
     */
    @Test
    fun `a member keeps the same video flow across recompositions`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false)),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val first = awaitItem()
            // Force more recompositions without changing who has video.
            controller.state.value = controller.state.value?.copy(
                audioLevels = persistentMapOf(A_LOCAL_MEMBER_ID to MatrixRtcAudioLevel(level = 0.4f, frameCount = 10)),
            )
            val later = consumeItemsUntilTimeout().last()

            assertThat(later.videoFrames[OWN_CAMERA_TILE_ID]).isSameInstanceAs(first.videoFrames[OWN_CAMERA_TILE_ID])
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A direct message is a grid of two like any other call (spec 003 R35): the other person
     * full-bleed with us as a thumbnail is retired, and no room-type input reaches the layout.
     */
    @Test
    fun `a DM call with one other person is a grid of two`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
                ),
                isDm = true,
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.isDm).isTrue()
            assertThat(state.spotlightTile).isNull()
            assertThat(state.gridTiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID, A_REMOTE_MEMBER_ID).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * A tile outside the detail window is still placed, from its reference: named, avatar only, no
     * badge and no video, never dropped (spec 003 R54). Its hero flag is on the reference, so a
     * share is a hero whether or not its record has arrived.
     */
    @Test
    fun `a tile outside the detail window is drawn from its reference`() = runTest {
        val participants = listOf(
            aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
            aSharingParticipant(A_REMOTE_MEMBER_ID),
            aCameraParticipant(ANOTHER_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
        )
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = participants,
                roster = aWindowedRoster(
                    aTile(A_REMOTE_MEMBER_ID, MatrixRtcTileKind.SCREEN_SHARE),
                    aTile(A_REMOTE_MEMBER_ID),
                    aTile(ANOTHER_REMOTE_MEMBER_ID, isSpeaking = true),
                    detailFor = setOf(MatrixRtcTileId(A_REMOTE_MEMBER_ID, MatrixRtcTileKind.PERSON)),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()

            assertThat(state.tiles.map { it.tileId })
                .containsExactly(OWN_CAMERA_TILE_ID, "$A_REMOTE_MEMBER_ID#SCREEN_SHARE", A_REMOTE_MEMBER_ID, ANOTHER_REMOTE_MEMBER_ID)
                .inOrder()
            val reference = state.tiles.single { it.memberId == ANOTHER_REMOTE_MEMBER_ID }
            assertThat(reference.hasDetail).isFalse()
            assertThat(reference.hasVideo).isFalse()
            assertThat(reference.isActiveSpeaker).isFalse()
            assertThat(reference.displayName).isNotEmpty()
            assertThat(state.tiles.single { it.memberId == A_REMOTE_MEMBER_ID && !it.isScreenShare }.hasDetail).isTrue()
            assertThat(state.heroes).containsExactly("$A_REMOTE_MEMBER_ID#SCREEN_SHARE")
            assertThat(state.videoFrames.keys).doesNotContain(ANOTHER_REMOTE_MEMBER_ID)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Double tap fills the stage with the tile and again brings it back; the HUD starts hidden and a tap shows it (spec 000 R1, R2, R8, R9). */
    @Test
    fun `fullscreen is entered and left by the toggle, with the HUD hidden on entry`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            assertThat(initial.fullscreenTileId).isNull()

            initial.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            val entered = consumeItemsUntilPredicate { it.fullscreenTileId == A_REMOTE_MEMBER_ID }.last()
            assertThat(entered.fullscreenTile?.memberId).isEqualTo(A_REMOTE_MEMBER_ID)
            assertThat(entered.isFullscreenChromeVisible).isFalse()

            entered.eventSink(StageChromeEvent.TapStage)
            val withChrome = consumeItemsUntilPredicate { it.isFullscreenChromeVisible }.last()
            assertThat(withChrome.fullscreenTileId).isEqualTo(A_REMOTE_MEMBER_ID)

            withChrome.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            // Two state writes, so possibly two emissions: the settled one has both.
            consumeItemsUntilPredicate { it.fullscreenTileId == null && !it.isFullscreenChromeVisible }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The HUD's close button leaves fullscreen and nothing else (000 R12), and the tile leaving ends it by itself (000 R19). */
    @Test
    fun `fullscreen ends on the close button and when the tile leaves the call`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(
                participants = listOf(
                    aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
                    aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
                ),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            val entered = consumeItemsUntilPredicate { it.fullscreenTileId == A_REMOTE_MEMBER_ID }.last()

            entered.eventSink(ElementCallScreenEvent.ExitFullscreen)
            val left = consumeItemsUntilPredicate { it.fullscreenTileId == null }.last()
            assertThat(controller.hangUpCount).isEqualTo(0)
            assertThat(controller.maximizedCalls).isEmpty()

            left.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            consumeItemsUntilPredicate { it.fullscreenTileId == A_REMOTE_MEMBER_ID }
            controller.state.value = controller.state.value?.copy(roster = emptyList<MatrixRtcTile>().previewRoster())
            val gone = consumeItemsUntilPredicate { it.fullscreenTileId == null }.last()
            assertThat(gone.tiles.map { it.memberId }).containsExactly(A_LOCAL_MEMBER_ID)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A tap waits a window of its own before it toggles, and a double tap inside it cancels it (spec 014 R14, R16). */
    @Test
    fun `a tap toggles the stage chrome after a short wait, and a double tap cancels it`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot(participants = twoCameras()))

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(StageChromeEvent.StageAppeared(isLandscape = false))
            assertThat(initial.isStageChromeVisible).isTrue()

            val tappedAt = currentTime
            initial.eventSink(StageChromeEvent.TapStage)
            consumeItemsUntilPredicate { !it.isStageChromeVisible }
            assertThat(currentTime - tappedAt).isEqualTo(CHROME_TAP_DELAY_MS)

            initial.eventSink(StageChromeEvent.TapStage)
            consumeItemsUntilPredicate { it.isStageChromeVisible }

            initial.eventSink(StageChromeEvent.TapStage)
            initial.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            val entered = consumeItemsUntilPredicate { it.fullscreenTileId == A_REMOTE_MEMBER_ID }.last()
            advanceTimeBy(CHROME_TAP_DELAY_MS * 2)
            runCurrent()
            expectNoEvents()
            assertThat(entered.isStageChromeVisible).isTrue()
            assertThat(entered.isFullscreenChromeVisible).isFalse()
        }
    }

    /** Chrome a scroll hid comes back two seconds after the scrolling stops; scrolling again restarts the wait (014 R18, R20). */
    @Test
    fun `scroll-hidden chrome returns once the scrolling has stopped for long enough`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot(participants = twoCameras()))

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(StageChromeEvent.StageAppeared(isLandscape = false))
            initial.eventSink(StageChromeEvent.UserScrolled(towardEnd = true))
            consumeItemsUntilPredicate { !it.isStageChromeVisible }

            initial.eventSink(StageChromeEvent.ScrollIdle)
            advanceTimeBy(CHROME_RETURN_DELAY_MS / 2)
            initial.eventSink(StageChromeEvent.UserScrolled(towardEnd = true))
            initial.eventSink(StageChromeEvent.ScrollIdle)
            val idleAt = currentTime
            consumeItemsUntilPredicate { it.isStageChromeVisible }
            assertThat(currentTime - idleAt).isEqualTo(CHROME_RETURN_DELAY_MS)
        }
    }

    /** Chrome a tap hid stays hidden whatever the scrolling does after, until a tap or a scroll toward the start (014 R19, R21). */
    @Test
    fun `tap-hidden chrome does not return by itself`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot(participants = twoCameras()))

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(StageChromeEvent.StageAppeared(isLandscape = false))
            initial.eventSink(StageChromeEvent.TapStage)
            consumeItemsUntilPredicate { !it.isStageChromeVisible }

            initial.eventSink(StageChromeEvent.ScrollIdle)
            advanceTimeBy(CHROME_RETURN_DELAY_MS * 2)
            runCurrent()
            expectNoEvents()

            initial.eventSink(StageChromeEvent.UserScrolled(towardEnd = false))
            consumeItemsUntilPredicate { it.isStageChromeVisible }
        }
    }

    /**
     * Held sideways the chrome starts hidden; leaving fullscreen yourself puts it back there, and a
     * departure ending it shows it (014 R10, R27, R28).
     */
    @Test
    fun `fullscreen ending resets the stage chrome, or shows it after a departure`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot(participants = twoCameras()))

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(StageChromeEvent.StageAppeared(isLandscape = true))
            consumeItemsUntilPredicate { !it.isStageChromeVisible }

            initial.eventSink(StageChromeEvent.TapStage)
            consumeItemsUntilPredicate { it.isStageChromeVisible }
            initial.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            initial.eventSink(ElementCallScreenEvent.ExitFullscreen)
            val left = consumeItemsUntilPredicate { it.fullscreenTileId == null && !it.isStageChromeVisible }.last()

            left.eventSink(ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID))
            consumeItemsUntilPredicate { it.fullscreenTileId == A_REMOTE_MEMBER_ID }
            controller.state.value = controller.state.value?.copy(roster = emptyList<MatrixRtcTile>().previewRoster())
            consumeItemsUntilPredicate { it.fullscreenTileId == null && it.isStageChromeVisible }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Until there is a stage there is nothing to look at and hang up stays in reach; TalkBack keeps the chrome up (014 R13, R24). */
    @Test
    fun `the stage chrome stays up with no stage, and while a screen reader runs`() = runTest {
        val controller = FakeElementCallController()

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val initial = awaitItem()
            initial.eventSink(StageChromeEvent.StageAppeared(isLandscape = true))
            controller.state.value = aConnectedSnapshot(participants = twoCameras())
            val items = listOf(initial) + consumeItemsUntilPredicate { it.tiles.isNotEmpty() && !it.isStageChromeVisible }
            assertThat(items.filter { it.tiles.isEmpty() }.map { it.isStageChromeVisible }).doesNotContain(false)

            initial.eventSink(StageChromeEvent.ScreenReaderChanged(isRunning = true))
            consumeItemsUntilPredicate { it.isStageChromeVisible }
            initial.eventSink(StageChromeEvent.TapStage)
            advanceTimeBy(CHROME_TAP_DELAY_MS * 2)
            runCurrent()
            expectNoEvents()
        }
    }

    private fun twoCameras() = listOf(
        aCameraParticipant(A_LOCAL_MEMBER_ID, isLocal = true, isCameraMuted = false),
        aCameraParticipant(A_REMOTE_MEMBER_ID, isLocal = false, isCameraMuted = false),
    )

    /** The core's tiles default to its shape for [participants]; pass [tiles] to rank them yourself. */
    @Test
    fun `the preferences sheet opens and closes, and its controls reach the controller`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val closed = awaitItem()
            assertThat(closed.settingsSheet).isNull()
            closed.eventSink(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.PREFERENCES))
            val open = consumeItemsUntilPredicate { it.settingsSheet == ElementCallSettingsSheet.PREFERENCES }.last()
            assertThat(open.showsReactions).isTrue()
            assertThat(open.playsReactionSounds).isTrue()

            open.eventSink(ElementCallScreenEvent.SetShowsReactions(false))
            open.eventSink(ElementCallScreenEvent.SetPlaysReactionSounds(false))
            open.eventSink(ElementCallScreenEvent.SetSoundEffectsVolume(0.8f))
            open.eventSink(ElementCallScreenEvent.PlaySoundEffectsVolumeSample)
            val changed = consumeItemsUntilPredicate { it.soundEffectsVolume == 0.8f }.last()
            assertThat(changed.showsReactions).isFalse()
            assertThat(changed.playsReactionSounds).isFalse()
            assertThat(controller.soundEffectsVolumeSampleCount).isEqualTo(1)

            changed.eventSink(ElementCallScreenEvent.DismissSettingsSheet)
            consumeItemsUntilPredicate { it.settingsSheet == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the developer options sheet opens and closes, and its controls reach the controller`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot())

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val closed = awaitItem()
            // Asked of the core only once the sheet is open.
            assertThat(closed.videoCodecs).isEmpty()
            closed.eventSink(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.DEVELOPER_OPTIONS))
            val open = consumeItemsUntilPredicate { it.settingsSheet == ElementCallSettingsSheet.DEVELOPER_OPTIONS }.last()
            assertThat(open.videoCodecs).containsExactlyElementsIn(controller.videoCodecs).inOrder()
            assertThat(open.membershipFormat).isEqualTo(MatrixRtcMembershipFormat.ROOM_STATE)
            assertThat(open.videoCodec).isEqualTo(MatrixRtcVideoCodec.AUTO)

            open.eventSink(ElementCallScreenEvent.ToggleTileStats)
            open.eventSink(ElementCallScreenEvent.SetMembershipFormat(MatrixRtcMembershipFormat.MSC))
            open.eventSink(ElementCallScreenEvent.SetVideoCodec(MatrixRtcVideoCodec.H264))
            open.eventSink(ElementCallScreenEvent.SetAllowsLivekitGetToken(true))
            val changed = consumeItemsUntilPredicate { it.allowsLivekitGetToken }.last()
            assertThat(changed.videoCodec).isEqualTo(MatrixRtcVideoCodec.H264)
            assertThat(changed.membershipFormat).isEqualTo(MatrixRtcMembershipFormat.MSC)
            assertThat(controller.toggleTileStatsCount).isEqualTo(1)

            changed.eventSink(ElementCallScreenEvent.DismissSettingsSheet)
            consumeItemsUntilPredicate { it.settingsSheet == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `developer options follow the host`() = runTest {
        val controller = FakeElementCallController(initialState = aConnectedSnapshot(), isDeveloperModeEnabled = false)

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()
            assertThat(state.isDeveloperModeEnabled).isFalse()
            // Refused where the screen handles it, not only absent from the menu (043 C6).
            state.eventSink(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.DEVELOPER_OPTIONS))
            runCurrent()
            expectNoEvents()
            state.eventSink(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.PREFERENCES))
            assertThat(consumeItemsUntilPredicate { it.settingsSheet != null }.last().settingsSheet).isEqualTo(ElementCallSettingsSheet.PREFERENCES)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `use room state saves room state, then closes the call`() = runTest {
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot().copy(
                connection = ElementCallConnection.Failed(ElementCallFailure.JoinRefused(errcode = null)),
                joiningFormat = MatrixRtcMembershipFormat.MSC,
            ),
            isDeveloperModeEnabled = false,
        )
        controller.setMembershipFormat(MatrixRtcMembershipFormat.MSC)

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val failed = awaitItem()
            assertThat(failed.joiningFormat).isEqualTo(MatrixRtcMembershipFormat.MSC)
            failed.eventSink(ElementCallScreenEvent.UseRoomStateAndClose)
            assertThat(controller.membershipFormatsAtHangUp).containsExactly(MatrixRtcMembershipFormat.ROOM_STATE)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** As the sender's tile names them (037 R7): "You" for this device, our name for another of ours, the Matrix ID without a name. */
    @Test
    fun `a reaction is named as its sender's tile is`() = runTest {
        val bob = UserId("@bob:example.org")
        val nameless = UserId("@nameless:example.org")
        val controller = FakeElementCallController(
            initialState = aConnectedSnapshot(participants = listOf(aLocalParticipant())).copy(
                roomMembers = persistentMapOf(bob to ElementCallRoomMember(bob, displayName = "Bob", avatarUrl = null)),
            ),
        )

        moleculeFlow(RecompositionMode.Immediate) { rememberElementCallScreenState(controller, aNavigator()) }.test {
            val state = awaitItem()
            state.reactions.test {
                controller.reactions.emit(aReaction(id = 1, memberId = A_LOCAL_MEMBER_ID, userId = A_USER_ID))
                controller.reactions.emit(aReaction(id = 2, memberId = "bobsPhone", userId = bob))
                controller.reactions.emit(aReaction(id = 3, memberId = "someone", userId = nameless))

                assertThat(awaitItem().isLocal).isTrue()
                awaitItem().let {
                    assertThat(it.isLocal).isFalse()
                    assertThat(it.senderName).isEqualTo("Bob")
                }
                assertThat(awaitItem().senderName).isEqualTo("@nameless:example.org")
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun aReaction(id: Long, memberId: String, userId: UserId) =
        MatrixRtcReaction(id = id, memberId = memberId, userId = userId, emoji = "🎉", spread = Duration.ZERO)

    private fun aConnectedSnapshot(
        participants: List<MatrixRtcParticipant> = emptyList(),
        tiles: List<MatrixRtcTile> = participants.previewTiles(),
        roster: MatrixRtcTileRoster = tiles.previewRoster(),
        isDm: Boolean = false,
    ) = ElementCallSnapshot(
        callData = ElementCallData(roomId = A_ROOM_ID, intent = MatrixRtcCallIntent.AUDIO, isStartingCall = true, isDm = false, skipsLobby = true),
        connection = ElementCallConnection.Connected,
        isMicrophonePermissionGranted = true,
        roster = roster,
        ownTile = participants.previewOwnTile(),
        isCameraEnabled = participants.previewOwnTile()?.hasVideo == true,
        isDm = isDm,
    )

    private fun aNavigator(
        onClose: () -> Unit = {},
        onMinimize: () -> Unit = {},
        onRequestCameraPermission: () -> Unit = {},
        onRequestScreenCapture: () -> Unit = {},
        onOpenAppSettings: () -> Unit = {},
    ) = object : ElementCallNavigator {
        override fun close() = onClose()
        override fun minimize() = onMinimize()
        override fun requestCameraPermission() = onRequestCameraPermission()
        override fun requestScreenCapture() = onRequestScreenCapture()
        override fun openAppSettings() = onOpenAppSettings()
    }
}
