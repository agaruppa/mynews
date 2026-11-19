package com.capyreader.app.ui.articles.feeds

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CapyIcon() {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var pressed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "MyNewsMarkScale",
    )

    Box(
        Modifier
            .padding(
                vertical = 18.dp,
                horizontal = 16.dp
            ),
    ) {
        Image(
            painter = painterResource(R.drawable.mynews_mark),
            contentDescription = null,
            modifier = Modifier
                .size(32.dp)
                .scale(scale)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) {
                    scope.launch {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        pressed = true
                        delay(150)
                        pressed = false
                    }
                }
        )
    }
}

@Preview
@Composable
private fun CapyIconPreview() {
    CapyIcon()
}
