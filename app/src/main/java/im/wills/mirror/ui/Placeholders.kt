package im.wills.mirror.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign

/**
 * What Mirror shows when TMDB has no picture (round 20, mockups/round20-placeholders).
 * People: dark grey with a head-and-shoulders figure. The figure is sized by the width and stands on the bottom edge,
 * so the round cast photo, the morph and the tall portrait on the person page all line up.
 * Titles: the "title card", a charcoal gradient with the title and year.
 */
private val FigureBg = Color(0xFF1C1D20)
private val FigureInk = Color(0xFF3A3C41)
val PlaceholderBrush = Brush.linearGradient(0f to Color(0xFF2B2D32), 1f to Color(0xFF17181B), start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))

@Composable
fun PersonFigure(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        drawRect(FigureBg)
        val s = size.width
        val shTop = size.height - .34f * s
        val hr = .19f * s
        drawCircle(FigureInk, radius = hr, center = Offset(s / 2, shTop - .03f * s - hr))
        drawRoundRect(FigureInk, Offset(.1f * s, shTop), Size(.8f * s, .6f * s), CornerRadius(.34f * s))
    }
}

/** A poster (or landscape card) with no artwork: the title, centred, and the year under it. Sizes in canvas px. */
@Composable
fun TitleCard(title: String, year: String, w: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(PlaceholderBrush).padding((w * .09f).px), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T(title, (w * .12f).coerceIn(15f, 40f), weight = 500, color = Color.White.copy(.88f), lineHeight = 1.12f, maxLines = 4, ellipsis = true, align = TextAlign.Center)
            if (year.isNotEmpty()) T(year, (w * .09f).coerceIn(12f, 26f), weight = 400, color = Color.White.copy(.45f), modifier = Modifier.padding(top = (w * .04f).px))
        }
    }
}
