/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl.rtc

import android.content.Context
import io.element.android.call.api.ElementCallDispatchers
import io.element.android.call.api.rtc.MatrixRtcCall
import io.element.android.call.api.rtc.MatrixRtcCallIntent
import io.element.android.call.api.rtc.MatrixRtcCallStatus
import io.element.android.call.api.rtc.MatrixRtcLeaveReason
import io.element.android.call.api.rtc.MatrixRtcLocalCamera
import io.element.android.call.api.rtc.MatrixRtcMediaSession
import io.element.android.call.api.rtc.MatrixRtcMembership
import io.element.android.call.api.rtc.MatrixRtcReactionKind
import io.element.android.call.api.rtc.MatrixRtcVideoCodec
import io.element.android.call.api.rtc.id.RoomId
import io.element.android.call.impl.util.childScope
import io.element.android.call.impl.util.runCatchingExceptions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rtc.FfiCallIntent
import org.matrix.rtc.FfiLeaveReason
import org.matrix.rtc.FfiLeaveSessionParams
import org.matrix.rtc.MediaSessionConfig
import org.matrix.rtc.RtcCall
import org.matrix.rtc.connectMediaSession
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

internal class RustMatrixRtcCall(
    private val rtcCall: RtcCall,
    override val roomId: RoomId,
    private val callScope: CoroutineScope,
    private val dispatchers: ElementCallDispatchers,
    private val ffiDispatcher: CoroutineDispatcher,
    /** Passed straight to the media session, which needs one for the screen capture. */
    private val context: Context,
) : MatrixRtcCall {
    override val slotId: String = rtcCall.slotId()
    override val memberId: String = rtcCall.memberId()
    override val intent: MatrixRtcCallIntent = when (rtcCall.callIntent()) {
        FfiCallIntent.AUDIO -> MatrixRtcCallIntent.AUDIO
        FfiCallIntent.VIDEO -> MatrixRtcCallIntent.VIDEO
    }

    private val _members = MutableStateFlow(emptyList<MatrixRtcMembership>())
    override val members: StateFlow<List<MatrixRtcMembership>> = _members

    override val memberCount: StateFlow<Int> = _members
        .map { it.size }
        .stateIn(callScope, SharingStarted.Eagerly, 0)

    private val _status = MutableStateFlow(rtcCall.status().map())
    override val status: StateFlow<MatrixRtcCallStatus> = _status

    private var mediaSession: RustMatrixRtcMediaSession? = null

    /** Set by the leave or the close, whichever comes first: after either there is nothing left to leave. */
    private val hasEnded = AtomicBoolean(false)

    /** Follow the slot's roster and the call's status: the current value first, then each change, until the room shuts down. */
    fun start() {
        callScope.launch {
            rtcCall.subscribeStatus().use {
                while (true) {
                    val status = runCatchingExceptions { it.next() }
                        .onFailure { error -> Timber.w(error, "MatrixRTC: status subscription for $roomId/$slotId failed") }
                        .getOrNull()
                        ?.map()
                        ?: break
                    Timber.i("MatrixRTC: $roomId/$slotId is $status")
                    _status.value = status
                }
            }
        }
        callScope.launch {
            val subscription = rtcCall.subscribeMembershipSnapshots()
            subscription.use {
                while (true) {
                    val snapshot = runCatchingExceptions { it.next() }
                        .onFailure { error -> Timber.w(error, "MatrixRTC: membership subscription for $roomId/$slotId failed") }
                        .getOrNull()
                        ?: break
                    val members = snapshot.map { member -> member.map() }
                    Timber.i("MatrixRTC: ${members.size} member(s) in $roomId/$slotId: ${members.map { member -> member.memberId }}")
                    _members.value = members
                }
            }
        }
    }

    override suspend fun raiseHand(): Result<Unit> = withContext(ffiDispatcher) {
        runCatchingExceptions { rtcCall.raiseHand() }
            .onFailure { Timber.w(it, "MatrixRTC: failed to raise our hand in $roomId/$slotId") }
    }

    override suspend fun lowerHand(): Result<Unit> = withContext(ffiDispatcher) {
        runCatchingExceptions { rtcCall.lowerHand() }
            .onFailure { Timber.w(it, "MatrixRTC: failed to lower our hand in $roomId/$slotId") }
    }

    override suspend fun sendReaction(kind: MatrixRtcReactionKind): Result<Unit> = withContext(ffiDispatcher) {
        runCatchingExceptions { rtcCall.sendReaction(emoji = kind.emoji, name = kind.name) }
            .map { }
            .onFailure { Timber.i("MatrixRTC: reaction ${kind.name} not sent in $roomId/$slotId: ${it.message}") }
    }

    override suspend fun connectMedia(
        camera: MatrixRtcLocalCamera,
        isSfuFallbackEnabled: Boolean,
        videoCodec: MatrixRtcVideoCodec,
        allowsLivekitGetToken: Boolean,
    ): Result<MatrixRtcMediaSession> = runCatchingExceptions {
        mediaSession?.let { return@runCatchingExceptions it }
        // The core takes the focus from the join and the account and tokens from the backend.
        val config = MediaSessionConfig(stability = null, sfuFallback = isSfuFallbackEnabled, allowLivekitGetToken = allowsLivekitGetToken)
        val ffiMediaSession = withContext(ffiDispatcher) { connectMediaSession(rtcCall, config) }
        RustMatrixRtcMediaSession(
            // The id the core minted at join time, which is also what the media roster reports us under.
            localMemberId = memberId,
            mediaSession = ffiMediaSession,
            // A child of the call scope, so leaving the call tears the media down with it.
            callScope = callScope.childScope(dispatchers.io, "MatrixRtcMediaSession-$roomId-$slotId"),
            ffiDispatcher = ffiDispatcher,
            context = context,
            camera = checkNotNull(camera as? RustMatrixRtcLocalCamera) { "the Rust media session publishes the Rust client's camera" },
            dispatchers = dispatchers,
            videoCodec = videoCodec,
        ).also {
            mediaSession = it
            it.start()
            Timber.d("MatrixRTC: media connected for $roomId/$slotId")
        }
    }.onFailure {
        Timber.w(it, "MatrixRTC: failed to connect media for $roomId/$slotId")
    }

    override suspend fun leave(reason: MatrixRtcLeaveReason?): Result<Unit> {
        if (!hasEnded.compareAndSet(false, true)) {
            // Hanging up and shutting the room down both leave.
            Timber.d("MatrixRTC: already left $roomId/$slotId")
            return Result.success(Unit)
        }
        mediaSession?.disconnect()
        mediaSession = null
        return withContext(ffiDispatcher) {
            runCatchingExceptions {
                rtcCall.leave(FfiLeaveSessionParams(leaveReason = reason?.let { FfiLeaveReason(code = it.code, reason = it.reason) }))
            }.onFailure {
                Timber.w(it, "MatrixRTC: failed to leave $roomId/$slotId")
            }
        }.also { callScope.cancel() }
    }

    override fun close() {
        // Stops the roster reader and any media. Does not leave: a dropped call expires through its delayed leave.
        hasEnded.set(true)
        mediaSession?.close()
        mediaSession = null
        callScope.cancel()
        rtcCall.close()
    }
}
