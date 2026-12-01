/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.call.ui.preview

import android.content.res.Configuration
import androidx.compose.ui.tooling.preview.Preview

/**
 * [PreviewsDayNight] at 1000dp high, for content longer than a phone screen that the screenshot would otherwise cut off,
 * as Element X's `PreviewWithLargeHeight`.
 */
@Preview(
    name = DAY_MODE_NAME,
    fontScale = 1f,
    heightDp = 1000,
)
@Preview(
    name = NIGHT_MODE_NAME,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    fontScale = 1f,
    heightDp = 1000,
)
annotation class PreviewsDayNightLargeHeight
