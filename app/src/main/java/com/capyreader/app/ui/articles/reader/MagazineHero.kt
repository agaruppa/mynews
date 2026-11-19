package com.capyreader.app.ui.articles.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/** How tall the hero takes out of the screen, and the bounds that keep it sane on any window. */
private const val HERO_HEIGHT_FRACTION = 0.4f

private val HERO_MIN_HEIGHT = 220.dp
private val HERO_MAX_HEIGHT = 420.dp

private val HERO_SHAPE = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)

/**
 * The magazine reader's opening picture: the same `imageURL` a magazine card shows, cropped to the
 * reader's column width with a dark scrim so the source name stays readable over any photo.
 */
@Composable
fun MagazineHero(
    imageURL: String,
    feedName: String,
    modifier: Modifier = Modifier,
) {
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val heroHeight = (screenHeight * HERO_HEIGHT_FRACTION)
        .coerceIn(HERO_MIN_HEIGHT, HERO_MAX_HEIGHT)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .clip(HERO_SHAPE)
    ) {
        AsyncImage(
            model = imageURL,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainer)
        )

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.4f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f),
                    )
                )
        )

        Text(
            text = feedName.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.5.sp),
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(16.dp),
        )
    }
}
