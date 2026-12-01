package io.github.jcastell7.modernt9.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * "Remove this word?" — shown after a long press on a suggestion.
 *
 * Drawn inside the keyboard rather than as a system dialog: an IME window cannot host an
 * ordinary `AlertDialog`. Only "Accept" removes anything; "Cancel", or a touch anywhere
 * outside the panel (the scrim in [KeyboardScreen]), dismisses it.
 */
@Composable
fun DeleteWordPrompt(
    word: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(T9Theme.popup)
            // Swallow taps on the panel itself so they do not reach the scrim and cancel.
            .clickable(enabled = true, onClick = {})
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("Remove from the dictionary?", color = T9Theme.textSecondary, fontSize = 14.sp)
        Text(
            word,
            color = T9Theme.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PromptButton("Cancel", T9Theme.textSecondary, onCancel)
            PromptButton("Accept", T9Theme.accent, onConfirm)
        }
    }
}

@Composable
private fun PromptButton(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) = Text(
    label,
    color = color,
    fontSize = 17.sp,
    fontWeight = FontWeight.Medium,
    modifier = Modifier
        .clip(RoundedCornerShape(6.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 10.dp),
)
