package com.app.leitor.ui.screens.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val Settle = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** Progresso 0..1 (com easing do CSS) de uma animação que começa em [delay] ms e dura [dur] ms. */
private fun at(t: Float, delay: Float, dur: Float): Float =
    Settle.transform(((t - delay) / dur).coerceIn(0f, 1f))

/**
 * Abertura do app (uma vez por inicialização): os 4 arcos se desenham girando até assentar, a letra
 * "a" aparece e o nome "akasha" sobe suavemente. Fundo sólido do tema (escuro #14161D / claro #F8F9FC).
 * Depois chama [onFinished]; se o app ainda estiver hidratando, entra a tela de carregamento (pulso).
 */
@Composable
fun OpeningSplash(onFinished: () -> Unit) {
    val p = if (isSystemInDarkTheme()) DarkPalette else LightPalette
    val clock = remember { Animatable(0f) } // milissegundos de animação
    LaunchedEffect(Unit) {
        clock.animateTo(1200f, tween(1200, easing = LinearEasing))
        delay(450) // respiro com a marca completa
        onFinished()
    }
    val t = clock.value

    Row(
        modifier = Modifier.fillMaxSize().background(p.scrim).semantics { contentDescription = "Carregando Akasha" },
        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(68.dp)) { drawIcon(t, p.ink) }
        Canvas(
            Modifier
                .height(40.dp)
                .width((40f * 199f / 48f).dp)
                .graphicsLayer {
                    val k = at(t, 550f, 650f)
                    alpha = k
                    translationY = (1f - k) * 8.dp.toPx()
                },
        ) { drawWordmark(p.ink) }
    }
}

/** Ícone (viewBox 12 12 176 176): anel gira de -32° a 0°, arcos se desenham em sequência, letra aparece. */
private fun DrawScope.drawIcon(t: Float, ink: Color) {
    val s = size.width / 176f
    withTransform({
        scale(s, s, Offset.Zero)
        translate(-12f, -12f)
    }) {
        rotate(-32f * (1f - at(t, 0f, 1150f)), pivot = Offset(100f, 100f)) {
            val starts = floatArrayOf(-75f, 15f, 105f, 195f)
            val delays = floatArrayOf(50f, 140f, 230f, 320f)
            starts.forEachIndexed { i, start ->
                val raw = ((t - delays[i]) / 900f).coerceIn(0f, 1f)
                val k = Settle.transform(raw)
                drawArc(
                    color = if (i == 0) Indigo else ink, // o 1º arco é o índigo da marca
                    startAngle = start,
                    sweepAngle = 72f * k,
                    useCenter = false,
                    topLeft = Offset(24f, 24f),
                    size = Size(152f, 152f),
                    alpha = (raw / 0.25f).coerceIn(0f, 1f),
                    style = Stroke(width = 15f, cap = StrokeCap.Butt),
                )
            }
        }
        val k = at(t, 280f, 750f)
        scale(0.92f + 0.08f * k, pivot = Offset(100f, 100f)) {
            rotate(8f, pivot = Offset(100f, 100f)) {
                drawCircle(ink, radius = 29f, center = Offset(97f, 99f), style = Stroke(width = 16f), alpha = k)
                drawRect(ink, topLeft = Offset(118f, 99f), size = Size(16f, 39f), alpha = k)
            }
        }
    }
}

/** Palavra "akasha" (viewBox 0 0 199 48) desenhada em vetor. */
private fun DrawScope.drawWordmark(ink: Color) {
    val s = size.height / 48f
    withTransform({ scale(s, s, Offset.Zero) }) {
        val stroke = Stroke(width = 6.5f)
        fun bowl(cx: Float) {
            drawCircle(ink, 10.25f, Offset(cx, 29f), style = stroke)
            drawRoundRect(ink, Offset(cx + 7f, 28f), Size(6.5f, 14.5f), CornerRadius(1f))
        }
        bowl(16.5f)                                                    // a
        drawRoundRect(ink, Offset(38f, 4f), Size(6.5f, 38.5f), CornerRadius(1.2f)) // k (haste)
        drawPath(
            Path().apply {
                moveTo(59.5f, 18.75f); lineTo(43.5f, 30.5f)
                moveTo(49.5f, 26.5f); lineTo(61f, 39.25f)
            },
            ink, style = Stroke(width = 6.5f, cap = StrokeCap.Round),
        )
        bowl(83.5f)                                                    // a
        drawPath(                                                      // s
            Path().apply {
                moveTo(122.5f, 20.8f)
                cubicTo(120.5f, 18.2f, 117.2f, 17.8f, 113.5f, 18.2f)
                cubicTo(109.2f, 18.6f, 107.2f, 21f, 107.4f, 23.8f)
                cubicTo(107.6f, 26.8f, 110.2f, 27.8f, 115.2f, 28.8f)
                cubicTo(120.5f, 29.8f, 123.4f, 31.4f, 123.2f, 34.8f)
                cubicTo(123f, 38.2f, 119.8f, 40f, 114.8f, 40f)
                cubicTo(110.8f, 40f, 107.8f, 38.8f, 106.2f, 36.8f)
            },
            ink, style = Stroke(width = 6.3f, cap = StrokeCap.Round),
        )
        drawRoundRect(ink, Offset(135f, 4f), Size(6.5f, 38.5f), CornerRadius(1.2f)) // h (haste)
        drawPath(                                                      // h (arco)
            Path().apply {
                arcTo(Rect(138.25f, 18.75f, 158.75f, 39.25f), 180f, 180f, true)
                lineTo(158.75f, 42.5f)
            },
            ink, style = stroke,
        )
        bowl(182.5f)                                                   // a
    }
}
