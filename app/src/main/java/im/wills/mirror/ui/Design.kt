package im.wills.mirror.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import im.wills.mirror.R
import kotlin.math.roundToInt

/**
 * The web app draws a fixed 1920x1080 canvas. Every size here is in those canvas px and is converted with [px]
 * (canvas px -> dp) and [tsp] (canvas px -> sp), so the layout matches the web app at any output size.
 */
object Canvas {
    const val W = 1920f
    const val H = 1080f
    /** dp per canvas px (0.5 on a 960x540 dp TV). */
    var scale = 0.5f
    var fontScale = 1f
    /** Screen pixels per canvas px. */
    var pxPerUnit = 1f
    /** Backdrop decode size in screen pixels (the full canvas). */
    var screenW = 1920
    var screenH = 1080
    /** Where the canvas starts on screen, in screen pixels (letterbox offset). */
    var originX = 0f
    var originY = 0f
    /** How far pages have stepped back for the side menu right now (1 = not at all; see sidePage). */
    var sideK = 1f
}

val Number.px: Dp get() = (toFloat() * Canvas.scale).dp
val Number.tsp: TextUnit get() = (toFloat() * Canvas.scale / Canvas.fontScale).sp
/** Canvas px to screen pixels (for graphicsLayer translations). */
val Number.spx: Float get() = toFloat() * Canvas.pxPerUnit

val Ink = Color(0xFFEFEFEF)
val Ink80 = Ink.copy(alpha = .8f)
val Ink60 = Ink.copy(alpha = .6f)
val Ink45 = Ink.copy(alpha = .45f)
val Ink20 = Ink.copy(alpha = .2f)
val Ink10 = Ink.copy(alpha = .1f)
val Focus = Color.White

/** --ease */
val Ease: Easing = CubicBezierEasing(.22f, .7f, .2f, 1f)
/** --spring, slight overshoot */
val SpringEase: Easing = CubicBezierEasing(.3f, 1.45f, .5f, 1f)
/** CSS "ease" */
val CssEase: Easing = CubicBezierEasing(.25f, .1f, .25f, 1f)
/** cubic-bezier(.4,0,.2,1), the fly */
val FlyEase: Easing = CubicBezierEasing(.4f, 0f, .2f, 1f)
/** Rails: a quick ease in and out, no bounce (round 2). */
val RailEase: Easing = CubicBezierEasing(.45f, 0f, .25f, 1f)
const val RAIL_MS = 260
/** A rail already in motion: ease out only. */
val RailGlide: Easing = CubicBezierEasing(0f, 0f, .2f, 1f)

// DM Sans variable. Browsers set the optical size axis from the font size (font-optical-sizing: auto),
// so each (weight, size) gets its own variation settings.
private val fonts = HashMap<Int, FontFamily>()

fun dmSans(weight: Int, sizePx: Float): FontFamily {
    val opsz = sizePx.coerceIn(9f, 40f).roundToInt()
    val key = weight * 100 + opsz
    // Android 7.x can't set a variable font's axes: it gets fixed copies of DM Sans cut at each weight Mirror uses
    if (android.os.Build.VERSION.SDK_INT < 26) return fonts.getOrPut(weight) { FontFamily(Font(staticFont(weight), FontWeight(weight))) }
    return fonts.getOrPut(key) {
        FontFamily(
            Font(
                R.font.dm_sans,
                FontWeight(weight),
                variationSettings = FontVariation.Settings(
                    FontVariation.weight(weight),
                    FontVariation.Setting("opsz", opsz.toFloat()),
                ),
            )
        )
    }
}

private fun staticFont(weight: Int) = when {
    weight <= 250 -> R.font.dm_sans_static_200
    weight <= 350 -> R.font.dm_sans_static_300
    weight <= 450 -> R.font.dm_sans_static_400
    weight <= 550 -> R.font.dm_sans_static_500
    weight <= 650 -> R.font.dm_sans_static_600
    else -> R.font.dm_sans_static_700
}

fun textStyle(sizePx: Float, weight: Int = 300, lineHeight: Float? = null, letterSpacingEm: Float = 0f): TextStyle =
    TextStyle(
        fontFamily = dmSans(weight, sizePx),
        fontWeight = FontWeight(weight),
        fontSize = sizePx.tsp,
        lineHeight = if (lineHeight != null) lineHeight.em else TextUnit.Unspecified,
        letterSpacing = letterSpacingEm.em,
    )

/** Plain text in canvas px. */
@Composable
fun T(
    text: String,
    sizePx: Float,
    modifier: Modifier = Modifier,
    weight: Int = 300,
    color: Color = Ink,
    colorProducer: ColorProducer? = null,
    lineHeight: Float? = null,
    letterSpacingEm: Float = 0f,
    maxLines: Int = Int.MAX_VALUE,
    ellipsis: Boolean = false,
    shadow: androidx.compose.ui.graphics.Shadow? = null,
    align: androidx.compose.ui.text.style.TextAlign? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = textStyle(sizePx, weight, lineHeight, letterSpacingEm).copy(color = color, shadow = shadow).let { if (align != null) it.copy(textAlign = align) else it },
        color = colorProducer,
        maxLines = maxLines,
        overflow = if (ellipsis || maxLines != Int.MAX_VALUE) TextOverflow.Ellipsis else TextOverflow.Clip,
        softWrap = true,
    )
}
