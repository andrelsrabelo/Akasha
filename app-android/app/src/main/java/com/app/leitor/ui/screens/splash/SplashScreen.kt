package com.app.leitor.ui.screens.splash

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal val Indigo = Color(0xFF6366F1)

/** Paleta do loader por tema (escuro: #14161D / #F2F4F8 — claro: #F8F9FC / #14161D). */
internal class LoaderPalette(val scrim: Color, val ink: Color, val shell: Color, val shellStrong: Color)

internal val DarkPalette = LoaderPalette(
    scrim = Color(0xFF14161D), ink = Color(0xFFF2F4F8),
    shell = Color(0xFF1E2229), shellStrong = Color(0xFF2A2F38),
)
internal val LightPalette = LoaderPalette(
    scrim = Color(0xFFF8F9FC), ink = Color(0xFF14161D),
    shell = Color(0xFFE3E6EE), shellStrong = Color(0xFFD2D6E2),
)

private val CssEaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * Tela de carregamento: o "app" desfocado ao fundo + véu translúcido do tema + ícone Akasha animado.
 * (Blur real em Android 12+; abaixo disso o véu fica mais opaco.)
 */
@Composable
fun SplashScreen() {
    val dark = isSystemInDarkTheme()
    val p = if (dark) DarkPalette else LightPalette
    val blurSupported = android.os.Build.VERSION.SDK_INT >= 31

    Box(Modifier.fillMaxSize().background(p.scrim).semantics { contentDescription = "Carregando Akasha" }) {
        AppShellPlaceholder(p, Modifier.fillMaxSize().blur(24.dp))
        Box(Modifier.fillMaxSize().background(p.scrim.copy(alpha = if (blurSupported) 0.62f else 0.92f)))
        AkashaLoader(ink = p.ink, modifier = Modifier.align(Alignment.Center))
    }
}

/** Silhueta do app (título, chips, grade de capas 2:3 e barra inferior) usada só como fundo desfocado. */
@Composable
private fun AppShellPlaceholder(p: LoaderPalette, modifier: Modifier = Modifier) {
    Column(modifier.statusBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth(0.4f).height(28.dp).clip(RoundedCornerShape(6.dp)).background(p.shellStrong))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(width = 110.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(p.shellStrong))
            Box(Modifier.size(width = 72.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(p.shell))
        }
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                repeat(3) {
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(p.shell))
                        Box(Modifier.padding(top = 8.dp).fillMaxWidth(0.8f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(p.shellStrong))
                    }
                }
            }
        }
        Box(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            repeat(5) { Box(Modifier.size(28.dp).clip(CircleShape).background(p.shellStrong)) }
        }
    }
}

/**
 * Ícone Akasha: 4 arcos de 72° ao redor da letra "a"; um destaque índigo percorre os arcos
 * (ciclo de 2,4s, defasagem de 0,6s por arco) — mesma animação do loader SVG.
 */
@Composable
fun AkashaLoader(ink: Color, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 104.dp) {
    val t = rememberInfiniteTransition(label = "akasha")
    val progress by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "cycle",
    )

    Canvas(modifier.size(size)) {
        val s = this.size.width / 176f // viewBox 12 12 176 176
        withTransform({
            scale(s, s, Offset.Zero)
            translate(-12f, -12f)
        }) {
            val starts = floatArrayOf(-75f, 15f, 105f, 195f)
            starts.forEachIndexed { i, start ->
                val phase = ((progress - i * 0.25f) % 1f + 1f) % 1f
                val f = highlight(phase)
                drawArc(
                    color = lerp(ink, Indigo, f),
                    startAngle = start,
                    sweepAngle = 72f,
                    useCenter = false,
                    topLeft = Offset(100f - 76f, 100f - 76f),
                    size = Size(152f, 152f),
                    alpha = 0.88f + 0.12f * f,
                    style = Stroke(width = 15f, cap = StrokeCap.Butt),
                )
            }
            // Letra "a": anel + haste, girados 8° em torno do centro.
            rotate(8f, pivot = Offset(100f, 100f)) {
                drawCircle(ink, radius = 29f, center = Offset(97f, 99f), style = Stroke(width = 16f))
                drawRect(ink, topLeft = Offset(118f, 99f), size = Size(16f, 39f), style = Fill)
            }
        }
    }
}

/** Keyframes CSS: 0%→0, 18%→1, 32%→1, 55%→0, 100%→0 (ease-in-out entre eles). */
private fun highlight(p: Float): Float {
    fun seg(a: Float, b: Float, from: Float, to: Float): Float {
        val x = ((p - a) / (b - a)).coerceIn(0f, 1f)
        return from + (to - from) * CssEaseInOut.transform(x)
    }
    return when {
        p < 0.18f -> seg(0f, 0.18f, 0f, 1f)
        p < 0.32f -> 1f
        p < 0.55f -> seg(0.32f, 0.55f, 1f, 0f)
        else -> 0f
    }
}
