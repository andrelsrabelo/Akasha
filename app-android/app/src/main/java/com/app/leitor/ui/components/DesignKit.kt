package com.app.leitor.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Componentes visuais comuns ao redesign (projeto Stitch "Comic Book Reader App"). */

val CardShape = RoundedCornerShape(20.dp)
val ScreenPadding = 16.dp

/** Cor de destaque para status "lido/concluído" (verde do design). */
val SuccessGreen = Color(0xFF34D399)

@Composable
fun CardSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit,
) {
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    if (onClick != null) {
        Surface(onClick = onClick, shape = CardShape, color = color, border = border, modifier = modifier, content = content)
    } else {
        Surface(shape = CardShape, color = color, border = border, modifier = modifier, content = content)
    }
}

@Composable
fun Pill(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
        color = content,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(container).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Pílula com contorno (gêneros, editora, filtros informativos). */
@Composable
fun OutlinePill(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    trailing: String? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(start = ScreenPadding, end = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        } else {
            Box(Modifier.size(width = 4.dp, height = 22.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = if (icon != null) 10.dp else 8.dp).weight(1f),
        )
        if (action != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(action, style = MaterialTheme.typography.labelLarge)
                Icon(Icons.AutoMirrored.Outlined.ArrowForwardIos, null, Modifier.padding(start = 4.dp).size(12.dp))
            }
        } else if (trailing != null) {
            Text(
                trailing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
    }
}

/** Barra superior das telas empilhadas: voltar + título + ações, com divisória. */
@Composable
fun StackTopBar(
    title: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Voltar") }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            actions()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

/** Ícone dentro de um quadrado arredondado (cabeçalhos de cards, botões secundários). */
@Composable
fun IconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Int = 44,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    tint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
) {
    Box(
        modifier.size(size.dp).clip(RoundedCornerShape((size / 3.5).dp)).background(container)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size((size / 2).dp))
    }
}

/** Cor estável por editora sem logo (o monograma é o reserva do [PublisherMonogram]). */
private val MonogramColors = listOf(
    Color(0xFFD6204E), Color(0xFF1F5FC4), Color(0xFF6262E4), Color(0xFF0E8F6E),
    Color(0xFFB7591B), Color(0xFF7B3FB8), Color(0xFF3A404A),
)

fun publisherColor(name: String): Color = MonogramColors[abs(name.hashCode()) % MonogramColors.size]

fun monogram(name: String): String {
    val words = name.split(' ', '-', '_').filter { it.isNotBlank() }
    return when {
        name.length <= 3 -> name.uppercase()
        words.size >= 2 -> words.take(2).joinToString("") { it.first().uppercase() }
        else -> name.take(2).uppercase()
    }
}

/** Logo da editora (assets, mesmo mapa do Web); sem logo conhecido, cai no monograma colorido. */
@Composable
fun PublisherMonogram(name: String, modifier: Modifier = Modifier, size: Int = 40) {
    val asset = androidx.compose.runtime.remember(name) { com.app.leitor.domain.model.PublisherLogos.assetFor(name) }
    if (asset != null) {
        Box(
            modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)).background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            coil3.compose.AsyncImage(
                model = "file:///android_asset/publishers/$asset",
                contentDescription = name,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = Modifier.size(size.dp).padding((size / 8).dp),
            )
        }
        return
    }
    Box(
        modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)).background(publisherColor(name)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            monogram(name),
            color = Color.White,
            style = if (size >= 64) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Black,
        )
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
