/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.impl.rtc

import com.google.common.truth.Truth.assertThat
import io.element.android.call.api.rtc.MatrixRtcStreamKind
import io.element.android.call.api.rtc.MatrixRtcVideoConstraints
import org.junit.Test
import org.matrix.rtc.FfiMediaConstraints
import org.matrix.rtc.FfiQualityLimit
import org.matrix.rtc.FfiVideoDetail

/** What reaches the core for one stream, with and without Low bandwidth mode (feature-hq 055 R1, R21). */
class LowBandwidthConstraintsTest {
    private val shown = MatrixRtcVideoConstraints.live(widthPx = 1080, heightPx = 720)
    private val paused = shown.copy(isVisible = false)
    private val released = shown.copy(isEnabled = false, isVisible = false)

    @Test
    fun `without the mode a stream asks for its drawn size, whatever its kind`() {
        val expected = FfiMediaConstraints(enabled = true, visible = true, detail = FfiVideoDetail.Dimensions(1080u, 720u))
        assertThat(shown.toFfi(MatrixRtcStreamKind.CAMERA, isLowBandwidth = false)).isEqualTo(expected)
        assertThat(shown.toFfi(MatrixRtcStreamKind.SCREEN_SHARE, isLowBandwidth = false)).isEqualTo(expected)
        assertThat(paused.toFfi(MatrixRtcStreamKind.CAMERA, isLowBandwidth = false))
            .isEqualTo(FfiMediaConstraints(enabled = true, visible = false, detail = FfiVideoDetail.Auto))
    }

    @Test
    fun `in the mode a camera is paused, and one released stays released`() {
        assertThat(shown.toFfi(MatrixRtcStreamKind.CAMERA, isLowBandwidth = true))
            .isEqualTo(FfiMediaConstraints(enabled = true, visible = false, detail = FfiVideoDetail.Auto))
        assertThat(released.toFfi(MatrixRtcStreamKind.CAMERA, isLowBandwidth = true))
            .isEqualTo(FfiMediaConstraints(enabled = false, visible = false, detail = FfiVideoDetail.Auto))
    }

    @Test
    fun `in the mode a shown share asks for its lowest layer, whatever its size`() {
        val lowest = FfiMediaConstraints(enabled = true, visible = true, detail = FfiVideoDetail.Quality(FfiQualityLimit.LOW))
        assertThat(shown.toFfi(MatrixRtcStreamKind.SCREEN_SHARE, isLowBandwidth = true)).isEqualTo(lowest)
        assertThat(MatrixRtcVideoConstraints.live(3840, 2160).toFfi(MatrixRtcStreamKind.SCREEN_SHARE, isLowBandwidth = true)).isEqualTo(lowest)
    }

    @Test
    fun `in the mode a share the stage paused stays paused`() {
        assertThat(paused.toFfi(MatrixRtcStreamKind.SCREEN_SHARE, isLowBandwidth = true))
            .isEqualTo(FfiMediaConstraints(enabled = true, visible = false, detail = FfiVideoDetail.Auto))
    }
}
