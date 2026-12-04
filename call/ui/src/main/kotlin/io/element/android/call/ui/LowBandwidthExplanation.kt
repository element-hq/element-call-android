/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.call.ui.preview.ElementCallPreview
import io.element.android.call.ui.preview.PreviewsDayNight
import io.element.android.call.ui.theme.ElementCallTheme
import kotlinx.coroutines.launch

/**
 * A control Low bandwidth mode makes unavailable, still enabled so that every input reaches why (feature-hq 055 R6, R8):
 * a tap, Enter or a TalkBack activation shows and speaks [explanation], a long press or a hover shows it, keyboard focus
 * shows it. [content] draws the control, calling `explain` from its click and applying the modifier.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LowBandwidthExplanation(
    explanation: String,
    content: @Composable (explain: () -> Unit, modifier: Modifier) -> Unit,
) {
    val tooltipState = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { LowBandwidthExplanationText(explanation) },
        state = tooltipState,
    ) {
        content(
            {
                scope.launch { tooltipState.show() }
                // A popup's text is not reliably read: said as well (034 precedent, CallInterruptions).
                view.announceLowBandwidth(explanation)
            },
            // Touch never focuses the button, so this is a keyboard or a D-pad.
            Modifier.onFocusChanged { if (it.isFocused) scope.launch { tooltipState.show() } },
        )
    }
}

/** Inverted against the call, as the banner's Cancel is, and in this component's palette rather than the host's theme. */
@Composable
private fun LowBandwidthExplanationText(explanation: String) {
    Text(
        text = explanation,
        style = ElementCallTheme.typography.bodySmRegular,
        color = ElementCallTheme.colors.iconOnSolidPrimary,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 280.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(ElementCallTheme.colors.bgActionPrimaryRest)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** Said once when the mode comes on, wherever it was turned on from; the banner itself is not a live region (055 C15). */
@Composable
internal fun AnnounceLowBandwidthMode(isLowBandwidthMode: Boolean) {
    val view = LocalView.current
    val on = stringResource(R.string.element_call_low_bandwidth_mode_on)
    var last by remember { mutableStateOf(isLowBandwidthMode) }
    LaunchedEffect(isLowBandwidthMode) {
        if (last == isLowBandwidthMode) return@LaunchedEffect
        last = isLowBandwidthMode
        if (isLowBandwidthMode) view.announceLowBandwidth(on)
    }
}

// Deprecated for live regions, which a popup and a one-off announcement do not have (034 precedent, CallInterruptions).
@Suppress("DEPRECATION")
internal fun View.announceLowBandwidth(text: String) = announceForAccessibility(text)

// A popup does not render in a screenshot, so its content is previewed alone.
@PreviewsDayNight
@Composable
internal fun LowBandwidthExplanationTextPreview() = ElementCallPreview {
    LowBandwidthExplanationText(stringResource(R.string.element_call_low_bandwidth_camera_unavailable))
}
