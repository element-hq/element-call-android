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

/** While our hand is up: that it is, and the way down in one tap, since the control that raised it may be behind More (feature-hq 009 R2, R17). */
@Composable
internal fun ElementCallRaisedHandBanner(isEnabled: Boolean, onLower: () -> Unit, modifier: Modifier = Modifier) {
    ElementCallBanner(
        icon = ElementCallTheme.icons.handRaised,
        text = stringResource(R.string.element_call_hand_raised_banner),
        cancelDescription = stringResource(R.string.element_call_a11y_lower_hand),
        onCancel = onLower,
        cancelTestTag = ElementCallTestTags.LOWER_HAND,
        isEnabled = isEnabled,
        modifier = modifier,
    )
}

@PreviewsDayNight
@Composable
internal fun ElementCallRaisedHandBannerPreview() = ElementCallPreview {
    ElementCallRaisedHandBanner(isEnabled = true, onLower = {}, modifier = Modifier.padding(8.dp))
}
