package ch.lkmc.combray.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ch.lkmc.combray.R

/** Show how far to pull without moving the native rendering surface. */
@Composable
internal fun ReloadPullIndicator(progress: Float, modifier: Modifier = Modifier) {
    if (progress <= 0f) return
    val description = stringResource(if (progress < 1f) R.string.pull_to_reload else R.string.release_to_reload)
    // One tick at the release threshold, matching the tab swipe's confirmation.
    val haptics = LocalHapticFeedback.current
    var announced by remember { mutableStateOf(false) }
    LaunchedEffect(progress) {
        if (progress >= 1f && !announced) {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            announced = true
        } else if (progress < 1f) {
            announced = false
        }
    }

    Surface(modifier = modifier, shape = CircleShape, shadowElevation = 4.dp) {
        CircularProgressIndicator(
            progress = { progress },
            modifier = Modifier.padding(8.dp).size(24.dp).semantics { contentDescription = description },
            strokeWidth = 3.dp,
        )
    }
}
