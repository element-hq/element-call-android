/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.api.rtc

import io.element.android.call.api.rtc.id.RoomId
import io.element.android.call.api.rtc.id.UserId
import kotlinx.coroutines.flow.StateFlow

/**
 * Our participation in a call, as the core's `RtcCall`: one `(roomId, slotId)` pair, joined with
 * [MatrixRtcRoom.joinCall].
 *
 * Membership. Media is attached separately with [connectMedia], and what participants are actually
 * publishing belongs to the [MatrixRtcMediaSession] that returns - but [members] is available from the
 * moment we join, before there is any media at all.
 */
interface MatrixRtcCall : AutoCloseable {
    val roomId: RoomId
    val slotId: String

    /** Our own MSC4143 member id, minted by the core for this join. */
    val memberId: String

    /** Voice or video, as the join stated it: the intent it was given (feature-hq 045 C6). */
    val intent: MatrixRtcCallIntent

    /**
     * Who the RTC core currently considers joined to this slot, ourselves included.
     *
     * The core's membership projection, not the media roster, so it is populated before - and
     * independently of - anything being published.
     */
    val members: StateFlow<List<MatrixRtcMembership>>

    /** How many memberships the core counts in this slot, ourselves included: the size of [members]. */
    val memberCount: StateFlow<Int>

    /** Where the call is, from the join on, with or without media. Ends on [MatrixRtcCallStatus.Ended]. */
    val status: StateFlow<MatrixRtcCallStatus>

    /**
     * Raise our hand on this membership. Our tile shows it at once; suspends until it has landed, however long signalling is
     * away, and succeeds early when a lower supersedes it or the call ends. Fails only on a refusal (feature-hq 034 C12).
     */
    suspend fun raiseHand(): Result<Unit>

    /** Lower our hand, as [raiseHand] raises it. A no-op while it is down. */
    suspend fun lowerHand(): Result<Unit>

    /**
     * Send a reaction on this membership. Fails inside the core's cooldown and when it has not landed within five seconds;
     * either way nothing is shown, ours included, since ours is drawn only when the core reports it (feature-hq 009 R12, R23).
     */
    suspend fun sendReaction(kind: MatrixRtcReactionKind): Result<Unit>

    /**
     * Connect to the media transport the call was joined on. Returns once the engine is up, without waiting for our own media
     * server, which the core connects as it would reconnect a lost one (feature-hq 034 C10).
     *
     * @param camera our camera for this attempt, from [MatrixRtcClient.camera]: the session publishes it and turns it
     * on and off, but does not own it, and leaves it to its owner to stop (feature-hq 045 R49).
     * @param isSfuFallbackEnabled see [io.element.android.call.api.ElementCallOptions.isSfuFallbackEnabled].
     * @param videoCodec what the camera and every screen share of this session publish with (feature-hq 043 C2).
     * @param allowsLivekitGetToken take the LiveKit token from our homeserver's `get_token` when our transport offers it,
     * `/sfu/get` otherwise (spec 049, temporary in the core).
     */
    suspend fun connectMedia(
        camera: MatrixRtcLocalCamera,
        isSfuFallbackEnabled: Boolean = false,
        videoCodec: MatrixRtcVideoCodec = MatrixRtcVideoCodec.AUTO,
        allowsLivekitGetToken: Boolean = false,
    ): Result<MatrixRtcMediaSession>

    /**
     * Leave the call, publishing a leave membership event. Returns without waiting for it to be sent: one attempt, and if it
     * fails the delayed leave or the membership's lifetime removes us (feature-hq 034 C10).
     */
    suspend fun leave(reason: MatrixRtcLeaveReason? = null): Result<Unit>
}

/**
 * One MSC4143 membership of an RTC session, as the core sees it.
 *
 * [memberId] is minted by the core, fresh for every join, and is what every sticky event, media
 * roster entry and frame-encryption report is keyed by. A device that rejoined without leaving
 * therefore appears under a new id; matching on [userId] and [deviceId] is the only way to
 * recognise it as the same device.
 */
data class MatrixRtcMembership(
    val memberId: String,
    val userId: UserId,
    /** Null when the membership was not encrypted, so no device could be attested. */
    val deviceId: String?,
    /** The MSC4143 application type, for instance `m.call`. Null when the membership did not say. */
    val application: String?,
)

/**
 * Why we are leaving a call. [code] is the machine-readable MSC4143 reason.
 */
data class MatrixRtcLeaveReason(
    val code: String,
    val reason: String? = null,
)
