package com.capyreader.app.ui.articles.magazine

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.jocmp.capy.Article

private val CARD_SHAPE = RoundedCornerShape(16.dp)

private const val HERO_IMAGE_ASPECT_RATIO = 1.6f
private const val CARD_IMAGE_ASPECT_RATIO = 1f

@Composable
fun MagazineCoverCard(
    article: Article,
    hero: Boolean,
    selected: Boolean,
    dim: Boolean,
    onSelect: () -> Unit,
) {
    val imageURL = article.imageURL

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .clickable(onClick = onSelect)
    ) {
        if (imageURL != null) {
            AsyncImage(
                model = imageURL,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(
                        if (hero) HERO_IMAGE_ASPECT_RATIO else CARD_IMAGE_ASPECT_RATIO
                    )
                    .clip(CARD_SHAPE)
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            )
        }

        Text(
            text = article.title,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
        )
    }
}

@Composable
fun PlaceholderMagazineCard(hero: Boolean) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surfaceContainer)
    )
}
