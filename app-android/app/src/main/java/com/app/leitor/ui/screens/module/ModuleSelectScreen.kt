package com.app.leitor.ui.screens.module

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.app.leitor.R
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.SuccessGreen

/**
 * Escolha do módulo logo após o login: HQs & Mangás ou Livros.
 * Dentro de cada módulo o app trata só daquele tipo; dá para trocar pelo menu do avatar.
 */
@Composable
fun ModuleSelectScreen(
    email: String?,
    comicsConfigured: Boolean,
    booksConfigured: Boolean,
    onSelect: (String) -> Unit,
    onSignOut: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.logo_dark),
                contentDescription = "Akasha",
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(44.dp).padding(top = 8.dp),
            )
            Text(
                "O que você quer ler hoje?",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 32.dp),
            )
            Text(
                "Cada biblioteca é separada: progresso, coleção, downloads e capas ficam no seu espaço.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            Column(Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ModuleCard(
                    icon = Icons.Outlined.CollectionsBookmark,
                    title = "HQs & Mangás",
                    subtitle = "Quadrinhos, mangás e webtoons · CBZ, ZIP, CBR, PDF",
                    configured = comicsConfigured,
                    onClick = { onSelect(FolderKind.COMICS) },
                )
                ModuleCard(
                    icon = Icons.Outlined.AutoStories,
                    title = "Livros",
                    subtitle = "E-books e documentos · EPUB, PDF, MOBI, AZW3, FB2, DJVU",
                    configured = booksConfigured,
                    onClick = { onSelect(FolderKind.BOOKS) },
                )
            }
            email?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 28.dp),
                )
            }
            TextButton(onClick = onSignOut) {
                Icon(Icons.AutoMirrored.Outlined.Logout, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                Text("Sair", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun ModuleCard(icon: ImageVector, title: String, subtitle: String, configured: Boolean, onClick: () -> Unit) {
    CardSurface(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (configured) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(14.dp), tint = SuccessGreen)
                        Text("Pasta configurada", style = MaterialTheme.typography.labelMedium, color = SuccessGreen, modifier = Modifier.padding(start = 4.dp))
                    } else {
                        Text("Configurar pasta ao entrar", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForwardIos, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
