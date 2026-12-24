package com.capyreader.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Material 3 shapes, a step softer than the stock scale (4 / 8 / 12 / 16 / 28):
 * chips and small containers 6, thumbnails and badges 10, cards and sheets 14,
 * large surfaces 20, dialogs keep 28.
 *
 * Nothing else about a corner changes: a screen that asks for `MaterialTheme.shapes.small`
 * (the article thumbnails, the placeholder rows) follows this scale, and the corners that are
 * drawn by hand with their own `RoundedCornerShape` stay as they were.
 */
val Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)
