package me.ash.reader.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val AiDigestBlue = Color(0xFF2E6FEC)
private val AiIconBackground = Color.White
private val AiIconHairline = Color(0x241B1B21)

private val AiDigestStar: ImageVector by lazy {
    ImageVector.Builder(
            name = "AiDigestStar",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        .apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 2.2f)
                curveTo(12.55f, 7.5f, 16.5f, 11.45f, 21.8f, 12f)
                curveTo(16.5f, 12.55f, 12.55f, 16.5f, 12f, 21.8f)
                curveTo(11.45f, 16.5f, 7.5f, 12.55f, 2.2f, 12f)
                curveTo(7.5f, 11.45f, 11.45f, 7.5f, 12f, 2.2f)
                close()
            }
        }
        .build()
}

@Composable
fun AiDigestIcon(modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(AiIconBackground)
            .border(0.5.dp, AiIconHairline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AiDigestStar,
            contentDescription = null,
            tint = AiDigestBlue,
            modifier = Modifier.size(size * 0.68f),
        )
    }
}
