/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.call.ui.preview.ElementCallPreview
import io.element.android.call.ui.preview.PreviewsDayNight
import io.element.android.call.ui.theme.ElementCallTheme

/** While Low bandwidth mode is on, in every call: that it is, and Cancel turns it off (feature-hq 055 R20). */
@Composable
internal fun LowBandwidthBanner(onCancel: () -> Unit, modifier: Modifier = Modifier) {
    ElementCallBanner(
        icon = ElementCallTheme.icons.cameraOff,
        text = stringResource(R.string.element_call_low_bandwidth_mode),
        cancelDescription = stringResource(R.string.element_call_a11y_turn_off_low_bandwidth_mode),
        onCancel = onCancel,
        cancelTestTag = ElementCallTestTags.LOW_BANDWIDTH_MODE_CANCEL,
        modifier = modifier,
    )
}

@PreviewsDayNight
@Composable
internal fun LowBandwidthBannerPreview() = ElementCallPreview {
    LowBandwidthBanner(onCancel = {}, modifier = Modifier.padding(8.dp))
}
