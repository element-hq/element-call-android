/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.call.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.ElementCallConnection
import io.element.android.call.api.ElementCallFailure
import io.element.android.call.api.ElementCallHandRequestFailure
import io.element.android.call.api.ElementCallInterruption
import io.element.android.call.api.rtc.MatrixRtcConnectionLossReason
import io.element.android.call.api.rtc.MatrixRtcMembershipFormat
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.id.UserId
import io.element.android.call.tests.testutils.EventsRecorder
import io.element.android.call.tests.testutils.assertNodeWithTextIsDisplayed
import io.element.android.call.tests.testutils.clickOn
import io.element.android.call.tests.testutils.clickOnContentDescription
import io.element.android.call.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test

/**
 * The control bar, driven the way a finger does: each button is one event, and which event depends on
 * what the state says. The events' effect is the controller's business and tested there.
 */
class ElementCallScreenTest : RobolectricTest() {
    @Test
    fun `every control sends its event`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent { ElementCallScreen(state = anElementCallScreenState(isScreenShareAvailable = true, eventSink = events)) }
        // The screen says on mount whether TalkBack runs; the buttons are the subject here.
        waitForIdle()
        events.clear()

        clickOnContentDescription(R.string.element_call_a11y_mute_microphone)
        clickOnContentDescription(R.string.element_call_a11y_turn_camera_on)
        clickOnContentDescription(R.string.element_call_a11y_start_screen_share)
        clickOnContentDescription(R.string.element_call_a11y_minimize_call)
        clickOnContentDescription(R.string.element_call_a11y_hang_up)

        events.assertList(
            listOf(
                ElementCallScreenEvent.ToggleMicrophoneMuted,
                ElementCallScreenEvent.ToggleCamera,
                ElementCallScreenEvent.ToggleScreenShare,
                ElementCallScreenEvent.Minimize,
                ElementCallScreenEvent.HangUp,
            )
        )
    }

    /** Offered from three people: tapped down it offers to raise, tapped up to lower (009 R4, R21). */
    @Test
    fun `the hand control is labelled by what it will do`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        var handRaisedIds by mutableStateOf(emptySet<String>())
        // The More sheet's row: the sheet itself needs a window of its own.
        setContent {
            ElementCallMoreSheetContent(
                state = anElementCallScreenState(participants = aSmallGroup(), handRaisedIds = handRaisedIds, eventSink = events),
            )
        }

        clickOn(R.string.element_call_raise_hand)
        handRaisedIds = setOf(A_LOCAL_MEMBER_ID)
        waitForIdle()
        clickOn(R.string.element_call_lower_hand)

        events.assertList(listOf(ElementCallScreenEvent.ToggleRaisedHand, ElementCallScreenEvent.ToggleRaisedHand))
    }

    /** One to one with our hand still up, the hand is the bar's fifth control, and the banner lowers it too (009 R2, R33). */
    @Test
    fun `a hand still up one to one can come down from the bar and from the banner`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        val participants = listOf(aLocalParticipant(), aRemoteParticipant())
        setContent {
            ElementCallScreen(
            state = anElementCallScreenState(participants = participants, handRaisedIds = setOf(A_LOCAL_MEMBER_ID), eventSink = events)
        )
        }
        waitForIdle()
        events.clear()

        onNodeWithTag(ElementCallTestTags.RAISED_HAND).performClick()
        onNodeWithTag(ElementCallTestTags.LOWER_HAND).assertIsNamedCancel(activity!!.getString(R.string.element_call_a11y_lower_hand)).performClick()

        events.assertList(listOf(ElementCallScreenEvent.ToggleRaisedHand, ElementCallScreenEvent.ToggleRaisedHand))
    }

    /** The explanations tell the user to select Cancel, so that is what a screen reader has to call it. */
    @Test
    fun `the low bandwidth banner's Cancel is named as it is drawn, and turns the mode off`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent { ElementCallScreen(state = anElementCallScreenState(isLowBandwidthMode = true, eventSink = events)) }
        waitForIdle()
        events.clear()

        onNodeWithTag(ElementCallTestTags.LOW_BANDWIDTH_MODE_CANCEL)
            .assertIsNamedCancel(activity!!.getString(R.string.element_call_a11y_turn_off_low_bandwidth_mode))
            .performClick()

        events.assertList(listOf(ElementCallScreenEvent.SetLowBandwidthMode(false)))
    }

    @Test
    fun `a failed raise is told, and OK dismisses it`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent { ElementCallScreen(state = anElementCallScreenState(handRequestFailure = ElementCallHandRequestFailure.RAISE, eventSink = events)) }
        waitForIdle()
        events.clear()

        assertNodeWithTextIsDisplayed(R.string.element_call_hand_raise_failed)
        clickOn(R.string.element_call_ok)

        events.assertList(listOf(ElementCallScreenEvent.DismissHandRequestFailure))
    }

    /** 034 R35, R36: the indicator opens the list, which goes on its own with the last cause. */
    @Test
    fun `the interruptions indicator opens the list, which closes with the last cause`() = runAndroidComposeUiTest<ComponentActivity> {
        var interruptions by mutableStateOf(listOf<ElementCallInterruption>(ElementCallInterruption.OthersMedia))
        setContent {
            ElementCallScreen(
                state = anElementCallScreenState(
                    participants = listOf(aLocalParticipant(), aRemoteParticipant()),
                    interruptions = interruptions,
                ),
            )
        }
        waitForIdle()

        clickOn(R.string.element_call_interruptions)
        assertNodeWithTextIsDisplayed(R.string.element_call_interruption_others_media)

        interruptions = emptyList()
        waitForIdle()
        onAllNodesWithText(activity!!.getString(R.string.element_call_interruption_others_media)).assertCountEquals(0)
    }

    /** 034 R15: the disabled hand says why the tap does nothing. */
    @Test
    fun `a disabled hand is labelled unavailable`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementCallMoreSheetContent(state = anElementCallScreenState(participants = aSmallGroup(), isRaiseHandEnabled = false))
        }
        waitForIdle()

        onNodeWithTag(ElementCallTestTags.RAISED_HAND)
            .assert(hasStateDescription(activity!!.getString(R.string.element_call_a11y_unavailable)))
            .assertIsNotEnabled()
    }

    /** The buttons are labelled by what tapping them does, so a muted call offers to unmute. */
    @Test
    fun `the labels follow the state`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            // Inspection mode: our tile has a picture here, and a real renderer wants a GL context the JVM has none of.
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ElementCallScreen(
                    state = anElementCallScreenState(
                        isMicrophoneMuted = true,
                        isCameraEnabled = true,
                        isScreenShareAvailable = true,
                        isScreenSharing = true,
                        // The switch-camera button is on our own tile, so we need one with a picture.
                        participants = listOf(aLocalParticipant()),
                        videoFrames = mapOf(OWN_CAMERA_TILE_ID to emptyFlow()),
                        eventSink = events,
                    ),
                )
            }
        }

        // The stage declares what it composes and the window it needs on mount; the buttons are the subject here.
        waitForIdle()
        events.clear()
        clickOnContentDescription(R.string.element_call_a11y_unmute_microphone)
        clickOnContentDescription(R.string.element_call_a11y_turn_camera_off)
        clickOnContentDescription(R.string.element_call_a11y_stop_screen_share)
        clickOnContentDescription(R.string.element_call_a11y_switch_camera)

        events.assertList(
            listOf(
                ElementCallScreenEvent.ToggleMicrophoneMuted,
                ElementCallScreenEvent.ToggleCamera,
                ElementCallScreenEvent.ToggleScreenShare,
                ElementCallScreenEvent.SwitchCamera,
            )
        )
    }

    /** 030 R14, R22, R38: "Calling…" under the room name, the callee read as "Calling" and their name, and inert. */
    @Test
    fun `a ringing DM says who it is calling, and the callee takes no tap`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        val callee = UserId("@paulina:example.org")
        setContent {
            ElementCallScreen(
                state = anElementCallScreenState(
                    connection = ElementCallConnection.Calling(callee, isRinging = true),
                    participants = listOf(aLocalParticipant()),
                    isDm = true,
                    eventSink = events,
                )
            )
        }

        assertNodeWithTextIsDisplayed(R.string.element_call_calling)
        val calling = activity!!.getString(R.string.element_call_a11y_calling, callee.value)
        onNodeWithContentDescription(calling).assertIsDisplayed()
        onNodeWithContentDescription(calling).performTouchInput { doubleClick() }
        assertThat(events.recorded().filterIsInstance<ElementCallScreenEvent.ToggleFullscreen>()).isEmpty()
    }

    /** Screen sharing is opt-in: a host that has not turned it on gets no button, not a dead one. */
    @Test
    fun `the screen share button is absent unless the host enabled it`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementCallScreen(state = anElementCallScreenState()) }

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_start_screen_share)).assertDoesNotExist()
        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_stop_screen_share)).assertDoesNotExist()
    }

    /** The top bar's button is a settings button (043 R1, R2); its menu holds Preferences alone without developer mode (R3, R4). */
    @Test
    fun `the settings menu holds preferences alone without developer mode`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent { ElementCallScreen(state = anElementCallScreenState(isDeveloperModeEnabled = false, eventSink = events)) }
        waitForIdle()
        events.clear()

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_more_options)).assertDoesNotExist()
        clickOnContentDescription(R.string.element_call_a11y_settings)
        onNodeWithTag(ElementCallTestTags.PREFERENCES).assertIsDisplayed()
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS).assertDoesNotExist()
        onNodeWithTag(ElementCallTestTags.PREFERENCES).performClick()

        events.assertSingle(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.PREFERENCES))
        // Choosing an entry closes the menu (R5).
        onNodeWithTag(ElementCallTestTags.PREFERENCES).assertDoesNotExist()
    }

    /** In developer mode the menu ends with Developer options, after Preferences, and it opens its own sheet (043 R3, R5). */
    @Test
    fun `the settings menu ends with developer options in developer mode`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent { ElementCallScreen(state = anElementCallScreenState(isDeveloperModeEnabled = true, eventSink = events)) }
        waitForIdle()
        events.clear()

        onNodeWithTag(ElementCallTestTags.SETTINGS).performClick()
        val preferences = onNodeWithTag(ElementCallTestTags.PREFERENCES).fetchSemanticsNode().boundsInRoot
        val developerOptions = onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS).fetchSemanticsNode().boundsInRoot
        assertThat(developerOptions.top).isAtLeast(preferences.bottom)
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS).performClick()

        events.assertSingle(ElementCallScreenEvent.ShowSettingsSheet(ElementCallSettingsSheet.DEVELOPER_OPTIONS))
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS).assertDoesNotExist()
    }

    @Test
    fun `each settings sheet is drawn for its entry, and none over a failed call`() = runAndroidComposeUiTest<ComponentActivity> {
        var state by mutableStateOf(anElementCallScreenState(isDeveloperModeEnabled = true, settingsSheet = ElementCallSettingsSheet.PREFERENCES))
        setContent { ElementCallScreen(state = state) }

        onNodeWithTag(ElementCallTestTags.PREFERENCES_SHEET).assertExists()
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS_SHEET).assertDoesNotExist()

        state = anElementCallScreenState(isDeveloperModeEnabled = true, settingsSheet = ElementCallSettingsSheet.DEVELOPER_OPTIONS)
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS_SHEET).assertExists()
        onNodeWithTag(ElementCallTestTags.PREFERENCES_SHEET).assertDoesNotExist()

        state = anElementCallScreenState(
            connection = ElementCallConnection.Failed(ElementCallFailure.JoinRefused(errcode = null)),
            isDeveloperModeEnabled = true,
            settingsSheet = ElementCallSettingsSheet.DEVELOPER_OPTIONS,
        )
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS_SHEET).assertDoesNotExist()
    }

    /** Preferences no longer holds Tile stats (043 R9, R10); Developer options does. */
    @Test
    fun `tile stats are in developer options, not in preferences`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        var showsDeveloperOptions by mutableStateOf(false)
        setContent {
            val state = anElementCallScreenState(isDeveloperModeEnabled = true, eventSink = events)
            if (showsDeveloperOptions) {
                ElementCallDeveloperOptionsContent(state = state)
            } else {
                ElementCallPreferencesContent(state = state)
            }
        }

        onNodeWithText(activity!!.getString(R.string.element_call_preferences_tile_stats)).assertDoesNotExist()
        onNodeWithText(activity!!.getString(R.string.element_call_preferences_developer_options)).assertDoesNotExist()

        showsDeveloperOptions = true
        onNodeWithTag(ElementCallTestTags.DEVELOPER_OPTIONS_TILE_STATS).performClick()
        events.assertSingle(ElementCallScreenEvent.ToggleTileStats)
    }

    /** Hidden reactions grey the sound switch, which keeps the user's choice and cannot be changed (043 R7). */
    @Test
    fun `with reactions hidden the sound switch is greyed and keeps its value`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            ElementCallPreferencesContent(
                state = anElementCallScreenState(showsReactions = false, playsReactionSounds = true, eventSink = events),
            )
        }
        waitForIdle()
        events.clear()

        val sounds = onNodeWithTag(ElementCallTestTags.PREFERENCES_PLAY_REACTION_SOUNDS)
        sounds.assertIsNotEnabled()
        sounds.assertIsOn()
        sounds.performClick()
        events.assertEmpty()

        onNodeWithTag(ElementCallTestTags.PREFERENCES_SHOW_REACTIONS).assertIsOff().performClick()
        events.assertSingle(ElementCallScreenEvent.SetShowsReactions(true))
    }

    /** Auto names its codec; each choice sends its value; the stored codec this device cannot encode shows Auto chosen. */
    @Test
    fun `developer options choose the format and the codec`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            ElementCallDeveloperOptionsContent(
                state = anElementCallScreenState(
                    isDeveloperModeEnabled = true,
                    videoCodec = MatrixRtcVideoCodec.AV1,
                    videoCodecs = listOf(MatrixRtcVideoCodec.AUTO, MatrixRtcVideoCodec.VP8, MatrixRtcVideoCodec.H264),
                    eventSink = events,
                ),
            )
        }
        waitForIdle()
        events.clear()

        onNodeWithText("Auto (VP8)").assertExists()
        onNodeWithTag(ElementCallTestTags.developerOptionsVideoCodec(MatrixRtcVideoCodec.AUTO)).assertIsSelected()
        onNodeWithTag(ElementCallTestTags.developerOptionsVideoCodec(MatrixRtcVideoCodec.AV1)).assertDoesNotExist()
        onNodeWithTag(ElementCallTestTags.developerOptionsMembershipFormat(MatrixRtcMembershipFormat.ROOM_STATE)).assertIsSelected()

        onNodeWithTag(ElementCallTestTags.developerOptionsMembershipFormat(MatrixRtcMembershipFormat.MSC)).performClick()
        onNodeWithTag(ElementCallTestTags.developerOptionsVideoCodec(MatrixRtcVideoCodec.H264)).performScrollTo().performClick()
        events.assertList(
            listOf(
                ElementCallScreenEvent.SetMembershipFormat(MatrixRtcMembershipFormat.MSC),
                ElementCallScreenEvent.SetVideoCodec(MatrixRtcVideoCodec.H264),
            )
        )
    }

    /** A failed join in MSC names the format and offers Room state first (043 R18, R18a); in Room state, neither. */
    @Test
    fun `a failed MSC join names the format and offers room state`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        var joiningFormat by mutableStateOf(MatrixRtcMembershipFormat.MSC)
        setContent {
            ElementCallScreen(
                state = anElementCallScreenState(
                    connection = ElementCallConnection.Failed(ElementCallFailure.JoinRefused(errcode = null)),
                    joiningFormat = joiningFormat,
                    eventSink = events,
                )
            )
        }
        waitForIdle()
        events.clear()

        assertNodeWithTextIsDisplayed(R.string.element_call_failure_join_refused)
        assertNodeWithTextIsDisplayed(R.string.element_call_failure_join_membership_format)
        onNodeWithTag(ElementCallTestTags.FAILURE_USE_ROOM_STATE).performClick()
        events.assertSingle(ElementCallScreenEvent.UseRoomStateAndClose)

        joiningFormat = MatrixRtcMembershipFormat.ROOM_STATE
        onNodeWithText(activity!!.getString(R.string.element_call_failure_join_membership_format)).assertDoesNotExist()
        onNodeWithTag(ElementCallTestTags.FAILURE_USE_ROOM_STATE).assertDoesNotExist()
    }

    /** After the join, the lost token endpoint in MSC says the format, in place of blaming the media server (R18). */
    @Test
    fun `a token endpoint lost in MSC names the format instead of the media server`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementCallScreen(
                state = anElementCallScreenState(
                    connection = ElementCallConnection.Failed(ElementCallFailure.ConnectionLost(MatrixRtcConnectionLossReason.TOKEN_ENDPOINT_UNSUPPORTED)),
                    joiningFormat = MatrixRtcMembershipFormat.MSC,
                )
            )
        }

        assertNodeWithTextIsDisplayed(R.string.element_call_failure_join_membership_format)
        onNodeWithText(activity!!.getString(R.string.element_call_failure_connection_refused)).assertDoesNotExist()
        onNodeWithTag(ElementCallTestTags.FAILURE_USE_ROOM_STATE).assertIsDisplayed()
    }

    /** The versions are in the sheet's About, for everyone (037 R17). */
    @Test
    fun `the preferences show the versions`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementCallPreferencesContent(state = anElementCallScreenState(libraryVersion = "1.2.3", coreVersion = "4.5.6"))
        }

        onNodeWithText(activity!!.getString(R.string.element_call_preferences_version, "1.2.3")).assertExists()
        onNodeWithText(activity!!.getString(R.string.element_call_preferences_core_version, "4.5.6")).assertExists()
    }

    /** There is no camera to switch while it is off: the button on our tile is only drawn with a picture to turn around. */
    @Test
    fun `switching the camera is not offered while the camera is off`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementCallScreen(state = anElementCallScreenState(isCameraEnabled = false, participants = listOf(aLocalParticipant()))) }

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_switch_camera)).assertDoesNotExist()
    }

    @Test
    fun `with a headset the audio button opens the picker and choosing a device selects it`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            ElementCallScreen(
            state = anElementCallScreenState(audioDevices = listOf(AN_EARPIECE, A_SPEAKER, A_BLUETOOTH_HEADSET), eventSink = events)
        )
        }
        waitForIdle()
        events.clear()

        clickOnContentDescription(R.string.element_call_audio_output_title)
        assertNodeWithTextIsDisplayed(R.string.element_call_audio_output_title)
        clickOn(R.string.element_call_audio_device_speaker)

        events.assertSingle(ElementCallScreenEvent.SelectAudioDevice(A_SPEAKER))
    }

    @Test
    fun `between the earpiece and the speaker alone the audio button toggles, with no picker`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            ElementCallScreen(
            state = anElementCallScreenState(audioDevices = listOf(AN_EARPIECE, A_SPEAKER), selectedAudioDevice = AN_EARPIECE, eventSink = events)
        )
        }
        waitForIdle()
        events.clear()

        clickOnContentDescription(R.string.element_call_audio_output_title)

        events.assertSingle(ElementCallScreenEvent.SelectAudioDevice(A_SPEAKER))
        onAllNodesWithText(activity!!.getString(R.string.element_call_audio_device_speaker)).assertCountEquals(0)
    }

    /** Upright, hiding the chrome takes the control bar and leaves the top bar (spec 014 R30). */
    @Test
    fun `hidden chrome upright is the control bar alone`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent { ElementCallScreen(state = anElementCallScreenState(participants = listOf(aLocalParticipant()), isStageChromeVisible = false)) }

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_hang_up)).assertDoesNotExist()
        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_minimize_call)).assertIsDisplayed()
    }

    /** One to one the picture is the whole screen, so upright the top bar goes with the control bar too (019 R30). */
    @Test
    fun `hidden chrome one to one upright takes the top bar as well`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementCallScreen(state = anElementCallScreenState(participants = listOf(aLocalParticipant(), aRemoteParticipant()), isStageChromeVisible = false))
        }

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_hang_up)).assertDoesNotExist()
        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_minimize_call)).assertDoesNotExist()
    }

    /** With three tiles the portrait top bar stays, as 014 R30 has it (019 R30). */
    @Test
    fun `hidden chrome with three upright keeps the top bar`() = runAndroidComposeUiTest<ComponentActivity> {
        setContent {
            ElementCallScreen(
                state = anElementCallScreenState(
                    participants = listOf(aLocalParticipant(), aRemoteParticipant(), aCrowdParticipant(1)),
                    isStageChromeVisible = false,
                ),
            )
        }

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_minimize_call)).assertIsDisplayed()
    }

    /** Our floating tile neither toggles the chrome nor goes fullscreen, and the tap is not the stage's (019 R14, R23). */
    @Test
    fun `in a small call a tap or a double tap on our tile does nothing`() = runAndroidComposeUiTest<ComponentActivity> {
        // With our camera on: off, our floating tile is not on the stage (030 R17).
        val events = setOneToOne()
        waitForIdle()
        val own = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID))

        events.clear()
        own.performTouchInput { click() }
        mainClock.advanceTimeBy(1_000)
        own.performTouchInput { doubleClick() }
        waitForIdle()
        assertThat(events.recorded().filter { it is StageChromeEvent.TapStage || it is ElementCallScreenEvent.ToggleFullscreen }).isEmpty()
    }

    /** From three people our tile is an inline card cropped to 4:3, and fullscreen is where we see all of what we send (019 R14). */
    @Test
    fun `in a small call of three a double tap on our tile goes fullscreen`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ElementCallScreen(
                    state = anElementCallScreenState(
                        participants = listOf(aLocalParticipant(), aRemoteParticipant(), aCrowdParticipant(0)),
                        eventSink = events,
                    ),
                )
            }
        }
        waitForIdle()
        val own = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID))

        events.clear()
        own.performTouchInput { doubleClick() }
        waitForIdle()
        events.assertList(listOf(StageChromeEvent.TapStage, ElementCallScreenEvent.ToggleFullscreen(OWN_CAMERA_TILE_ID)))
    }

    /** Dropped after a slow drag, our floating tile goes to the corner it was let go nearest (019 R21). */
    @Test
    fun `a slow drag drops our tile on the nearest corner`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()
        val tile = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID))
        val start = tile.fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput { swipe(start, Offset(60f, 200f), durationMillis = 1_500) }
        waitForIdle()

        assertThat(events.moves()).containsExactly(ElementCallOwnTileCorner.TOP_LEFT)
    }

    /** A flick carries our tile to the corner it was thrown towards, though it was let go in its own quadrant (019 R21). */
    @Test
    fun `a flick carries our tile to the corner it was thrown towards`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()
        val start = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID)).fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput {
            down(start)
            repeat(6) { moveBy(Offset(-8f, 0f), delayMillis = 8) }
            up()
        }
        waitForIdle()

        assertThat(events.moves()).containsExactly(ElementCallOwnTileCorner.BOTTOM_LEFT)
    }

    /** The same flick held still before letting go is a drop: no motion is left to carry (contract C5). */
    @Test
    fun `a flick that rests before the release is a drop`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()
        val start = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID)).fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput {
            down(start)
            repeat(6) { moveBy(Offset(-8f, 0f), delayMillis = 8) }
            advanceEventTime(300)
            up()
        }
        waitForIdle()

        assertThat(events.moves()).containsExactly(ElementCallOwnTileCorner.BOTTOM_RIGHT)
    }

    /** A tap on the camera button switches the camera and moves nothing (019 R22). */
    @Test
    fun `a tap on the camera button switches the camera and does not move our tile`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()

        clickOnContentDescription(R.string.element_call_a11y_switch_camera)
        waitForIdle()

        assertThat(events.recorded()).contains(ElementCallScreenEvent.SwitchCamera)
        assertThat(events.moves()).isEmpty()
    }

    /** A drag that starts on the camera button moves our tile and does not switch the camera (019 R22). */
    @Test
    fun `a drag from the camera button moves our tile and does not switch the camera`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()
        val button = onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_switch_camera)).fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput { swipe(button, Offset(60f, 200f), durationMillis = 1_500) }
        waitForIdle()

        assertThat(events.moves()).containsExactly(ElementCallOwnTileCorner.TOP_LEFT)
        assertThat(events.recorded()).doesNotContain(ElementCallScreenEvent.SwitchCamera)
    }

    /** With a single camera there is nothing to switch to, so no button (019 R24). */
    @Test
    fun `with one camera our tile has no switch button`() = runAndroidComposeUiTest<ComponentActivity> {
        setOneToOne(isCameraSwitchAvailable = false)

        onNodeWithContentDescription(activity!!.getString(R.string.element_call_a11y_switch_camera)).assertDoesNotExist()
    }

    /** A screen reader hears our floating tile with its camera and its corner (019 R26). */
    @Test
    fun `our floating tile is announced with its camera and its corner`() = runAndroidComposeUiTest<ComponentActivity> {
        setOneToOne()

        onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID))
            .assert(hasContentDescription("You, Camera on, Bottom right"))
    }

    /** A drag does not exist for TalkBack, so our floating tile offers the other three corners as actions (019 R25). */
    @Test
    fun `our floating tile offers to move to the three other corners`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = setOneToOne()
        val tile = onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID))

        val actions = tile.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(actions.map { it.label }).containsExactly("Move to top left", "Move to top right", "Move to bottom left")
        // Ours never goes fullscreen in a small call (019 R14).
        assertThat(actions.map { it.label }).doesNotContain(activity!!.getString(R.string.element_call_a11y_enter_fullscreen))

        runOnUiThread { actions.first { it.label == "Move to top left" }.action() }
        assertThat(events.moves()).containsExactly(ElementCallOwnTileCorner.TOP_LEFT)
    }

    private fun SemanticsNodeInteraction.assertIsNamedCancel(clickLabel: String) = this
        .assertTextEquals("Cancel")
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        .assert(SemanticsMatcher("click label is '$clickLabel'") { it.config.getOrNull(SemanticsActions.OnClick)?.label == clickLabel })

    private fun androidx.compose.ui.test.AndroidComposeUiTest<ComponentActivity>.setOneToOne(
        isCameraSwitchAvailable: Boolean = true,
    ): EventsRecorder<ElementCallScreenEvent> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ElementCallScreen(
                    state = anElementCallScreenState(
                        participants = listOf(aLocalParticipant(), aRemoteParticipant()),
                        isCameraEnabled = true,
                        isCameraPermissionGranted = true,
                        isCameraSwitchAvailable = isCameraSwitchAvailable,
                        videoFrames = mapOf(OWN_CAMERA_TILE_ID to emptyFlow(), A_REMOTE_MEMBER_ID to emptyFlow()),
                        eventSink = events,
                    ),
                )
            }
        }
        waitForIdle()
        events.clear()
        return events
    }

    private fun EventsRecorder<ElementCallScreenEvent>.moves() = recorded().filterIsInstance<SmallCallEvent.MoveOwnTile>().map { it.corner }

    /** A tap on a tile is the stage's tap, sent on its touch-up; a double tap is fullscreen and no second tap (014 R14, R16). */
    @Test
    fun `a tap on a tile taps the stage and a double tap goes fullscreen`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ElementCallScreen(state = anElementCallScreenState(participants = listOf(aLocalParticipant(), aRemoteParticipant()), eventSink = events))
            }
        }
        waitForIdle()
        val tile = onNodeWithTag(ElementCallTestTags.tile(A_REMOTE_MEMBER_ID))

        events.clear()
        tile.performTouchInput { click() }
        waitForIdle()
        events.assertList(listOf(StageChromeEvent.TapStage))

        // Past the double-tap timeout, so the next touch is a new gesture rather than the second half of this one.
        mainClock.advanceTimeBy(1_000)
        events.clear()
        tile.performTouchInput { doubleClick() }
        waitForIdle()
        events.assertList(listOf(StageChromeEvent.TapStage, ElementCallScreenEvent.ToggleFullscreen(A_REMOTE_MEMBER_ID)))
    }

    /** A swipe up a grid long enough to scroll is the user's scroll toward the end, and its rest is reported (014 R18, R20). */
    @Test
    fun `a swipe up a long grid reports the scroll and its rest`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                ElementCallScreen(
                    state = anElementCallScreenState(
                        participants = listOf(aLocalParticipant(), aRemoteParticipant()) + (1..30).map { aCrowdParticipant(it) },
                        eventSink = events,
                    ),
                )
            }
        }
        waitForIdle()

        events.clear()
        onNodeWithTag(ElementCallTestTags.tile(OWN_CAMERA_TILE_ID)).performTouchInput { swipeUp() }
        waitForIdle()

        val chromeEvents = events.recorded().filterIsInstance<StageChromeEvent>()
        assertThat(chromeEvents.first()).isEqualTo(StageChromeEvent.UserScrolled(towardEnd = true))
        assertThat(chromeEvents.last()).isEqualTo(StageChromeEvent.ScrollIdle)
        assertThat(chromeEvents).doesNotContain(StageChromeEvent.UserScrolled(towardEnd = false))
        assertThat(chromeEvents).doesNotContain(StageChromeEvent.TapStage)
    }

    /** A tap in the gap between two tiles reaches neither and is still the stage's tap (014 R14). */
    @Test
    fun `a tap between the tiles taps the stage`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<ElementCallScreenEvent>()
        val hooks = CallStageTestHooks()
        setContent {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalCallStageTestHooks provides hooks) {
                ElementCallScreen(
                    state = anElementCallScreenState(
                        participants = listOf(aLocalParticipant(), aRemoteParticipant()) + (1..2).map { aCrowdParticipant(it) },
                        eventSink = events,
                    ),
                )
            }
        }
        waitForIdle()
        val firstRow = hooks.layout!!.tiles.values.sortedBy { it.top }.take(2).sortedBy { it.left }
        assertThat(firstRow[1].left).isGreaterThan(firstRow[0].right)
        // The stage's grid starts below the top bar: what the root has above the stage's own height.
        val gridTop = onRoot().fetchSemanticsNode().size.height - hooks.stageSize.height
        val gap = Offset((firstRow[0].right + firstRow[1].left) / 2, gridTop + firstRow[0].center.y)

        events.clear()
        onRoot().performTouchInput { click(gap) }
        waitForIdle()
        events.assertList(listOf(StageChromeEvent.TapStage))
    }
}
