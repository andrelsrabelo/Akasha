package com.app.leitor.ui.screens.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.leitor.data.local.db.dao.HistoryRow
import com.app.leitor.data.repository.ReadingHistoryRepository.Companion.dayOf
import com.app.leitor.ui.components.CardSurface
import com.app.leitor.ui.components.ScreenPadding
import com.app.leitor.ui.components.SectionHeader
import com.app.leitor.ui.components.StackTopBar
import com.app.leitor.ui.components.SuccessGreen
import com.app.leitor.ui.screens.series.CoverImage
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val PT = Locale.forLanguageTag("pt-BR")
private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT)
private val SHORT = DateTimeFormatter.ofPattern("dd MMM", PT)

/** Calendário de leituras: estatísticas do ano, mês dia a dia, concluídos e em andamento. */
@Composable
fun ReadingCalendarScreen(onBack: () -> Unit, onOpenEdition: (String) -> Unit, vm: ReadingCalendarViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<HistoryRow?>(null) }
    val noun = if (ui.isBooks) "livros" else "edições"

    Column(Modifier.fillMaxSize()) {
        StackTopBar("Calendário de leituras", onBack)
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            // ---- Ano ----
            item(key = "year") {
                Row(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::previousYear) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Ano anterior") }
                    Text("${ui.year}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    IconButton(onClick = vm::nextYear) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Próximo ano") }
                }
            }
            // ---- Estatísticas ----
            item(key = "stats") {
                val s = ui.stats
                Column(Modifier.padding(horizontal = ScreenPadding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stat(Icons.Outlined.EmojiEvents, "${s.finished}", "$noun concluídos", Modifier.weight(1f), SuccessGreen)
                        Stat(Icons.Outlined.Schedule, formatDuration(s.totalMs), "tempo lendo", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stat(Icons.Outlined.CalendarMonth, "${s.daysWithReading}", "dias com leitura", Modifier.weight(1f))
                        Stat(Icons.Outlined.LocalFireDepartment, "${s.currentStreak}", "dias seguidos (recorde ${s.longestStreak})", Modifier.weight(1f), Color(0xFFFF8A3D))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stat(Icons.Outlined.Speed, s.avgDaysPerRead?.let { "%.1f".format(PT, it) } ?: "—", "dias em média por leitura", Modifier.weight(1f))
                        Stat(Icons.Outlined.MenuBook, "${s.pages}", if (ui.isBooks) "páginas (aprox.)" else "páginas", Modifier.weight(1f))
                    }
                    s.fastest?.let {
                        Text(
                            "Leitura mais rápida: ${it.entry.title} — ${dayCount(ReadingCalendarViewModel.daysBetween(it))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // ---- Concluídos por mês ----
            item(key = "bars") {
                SectionHeader("Concluídos por mês", Modifier.padding(horizontal = ScreenPadding).padding(top = 20.dp))
                MonthBars(ui.perMonth, ui.month.monthValue, onSelect = vm::showMonth)
            }
            // ---- Mês ----
            item(key = "month") {
                MonthCalendar(ui, onPrev = vm::previousMonth, onNext = vm::nextMonth, onSelect = vm::selectDay)
            }
            // ---- Dia selecionado ----
            ui.selectedDay?.let { day ->
                item(key = "day") { DayDetail(day, ui.days[day]) }
            }
            // ---- Em andamento ----
            if (ui.inProgress.isNotEmpty()) {
                item(key = "progress-h") { SectionHeader("Lendo agora", Modifier.padding(horizontal = ScreenPadding).padding(top = 20.dp), trailing = "${ui.inProgress.size}") }
                items(ui.inProgress, key = { "p" + it.entry.id }) { r ->
                    HistoryCard(r, onClick = { onOpenEdition(r.entry.fileId) }, onEdit = { editing = r })
                }
            }
            // ---- Concluídos no ano ----
            item(key = "done-h") { SectionHeader("Concluídos em ${ui.year}", Modifier.padding(horizontal = ScreenPadding).padding(top = 20.dp), trailing = "${ui.finishedInYear.size}") }
            if (ui.loaded && ui.finishedInYear.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Nada concluído em ${ui.year} ainda. As leituras são registradas automaticamente quando você lê no app.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp),
                    )
                }
            }
            items(ui.finishedInYear, key = { "d" + it.entry.id }) { r ->
                HistoryCard(r, onClick = { editing = r }, onEdit = { editing = r })
            }
        }
    }

    editing?.let { r -> EditEntryDialog(r, onDismiss = { editing = null }, onSave = { s, f -> vm.updateDates(r, s, f); editing = null }, onDelete = { vm.delete(r); editing = null }) }
}

@Composable
private fun Stat(icon: ImageVector, value: String, label: String, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    CardSurface(modifier) {
        Column(Modifier.padding(12.dp)) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
private fun MonthBars(perMonth: IntArray, selectedMonth: Int, onSelect: (Int) -> Unit) {
    val max = (perMonth.maxOrNull() ?: 0).coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().height(120.dp).padding(horizontal = ScreenPadding, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (m in 1..12) {
            val n = perMonth[m - 1]
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable { onSelect(m) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                if (n > 0) Text("$n", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Box(
                    Modifier.fillMaxWidth().height((70f * n / max).dp.coerceAtLeast(3.dp)).clip(RoundedCornerShape(4.dp))
                        .background(
                            if (m == selectedMonth) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.primary.copy(alpha = if (n > 0) 0.45f else 0.12f),
                        ),
                )
                Text(
                    java.time.Month.of(m).getDisplayName(TextStyle.NARROW, PT).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (m == selectedMonth) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun MonthCalendar(ui: CalendarUi, onPrev: () -> Unit, onNext: () -> Unit, onSelect: (LocalDate) -> Unit) {
    val ym = ui.month
    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 12.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrev) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Mês anterior") }
                Text(
                    ym.month.getDisplayName(TextStyle.FULL, PT).replaceFirstChar { it.uppercase() } + " ${ym.year}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onNext) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Próximo mês") }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("D", "S", "T", "Q", "Q", "S", "S").forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
            }
            val first = ym.atDay(1)
            val offset = first.dayOfWeek.value % 7 // domingo = 0
            val cells = offset + ym.lengthOfMonth()
            val today = LocalDate.now()
            for (week in 0 until (cells + 6) / 7) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    for (col in 0..6) {
                        val dayNum = week * 7 + col - offset + 1
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                            if (dayNum in 1..ym.lengthOfMonth()) {
                                val date = ym.atDay(dayNum)
                                val info = ui.days[date]
                                val minutes = (info?.activeMs ?: 0L) / 60_000
                                val heat = when {
                                    info == null || (info.activeMs == 0L && info.pages == 0) -> 0f
                                    minutes < 15 -> 0.25f
                                    minutes < 45 -> 0.45f
                                    minutes < 90 -> 0.7f
                                    else -> 0.95f
                                }
                                val selected = date == ui.selectedDay
                                Box(
                                    Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
                                        .background(if (heat > 0f) MaterialTheme.colorScheme.primary.copy(alpha = heat) else Color.Transparent)
                                        .border(
                                            if (selected) 2.dp else if (date == today) 1.dp else 0.dp,
                                            if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable { onSelect(date) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "$dayNum",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal,
                                        color = if (heat >= 0.45f) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (!info?.finished.isNullOrEmpty()) {
                                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(6.dp).clip(CircleShape).background(SuccessGreen))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Menos", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(0.12f, 0.25f, 0.45f, 0.7f, 0.95f).forEach {
                    Box(Modifier.padding(horizontal = 2.dp).size(12.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = it)))
                }
                Text("Mais tempo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(8.dp).clip(CircleShape).background(SuccessGreen))
                Text(" concluído", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DayDetail(day: LocalDate, info: DayInfo?) {
    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                day.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", PT)).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            if (info == null || (info.activeMs == 0L && info.pages == 0 && info.finished.isEmpty())) {
                Text("Nenhuma leitura neste dia.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            if (info.activeMs > 0 || info.pages > 0) {
                Text("${formatDuration(info.activeMs)} lendo · ${info.pages} páginas", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            info.reads.forEach { (title, ms) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AutoStories, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(title, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatDuration(ms), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            info.finished.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.EmojiEvents, null, Modifier.size(16.dp), tint = SuccessGreen)
                    Text("Concluiu ${r.entry.title}", Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = SuccessGreen)
                }
            }
        }
    }
}

@Composable
private fun HistoryCard(r: HistoryRow, onClick: () -> Unit, onEdit: () -> Unit) {
    val e = r.entry
    CardSurface(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 5.dp), onClick = onClick) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(r.coverPath, e.title, Modifier.width(48.dp).height(70.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (e.seriesTitle.isNotBlank() && e.seriesTitle != e.title) {
                    Text(e.seriesTitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val start = dayOf(e.startedAt).format(SHORT)
                val line = if (e.finishedAt != null) {
                    "$start → ${dayOf(e.finishedAt).format(SHORT)} · ${dayCount(ReadingCalendarViewModel.daysBetween(r))}"
                } else {
                    "Desde $start · ${dayCount(ReadingCalendarViewModel.daysBetween(r))}"
                }
                Text(line, style = MaterialTheme.typography.labelMedium, color = if (e.finishedAt != null) SuccessGreen else MaterialTheme.colorScheme.primary)
                if (e.activeMs > 0) Text("${formatDuration(e.activeMs)} de leitura", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onEdit) { Text("Editar") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditEntryDialog(r: HistoryRow, onDismiss: () -> Unit, onSave: (Long, Long?) -> Unit, onDelete: () -> Unit) {
    var start by remember { mutableStateOf(dayOf(r.entry.startedAt)) }
    var finish by remember { mutableStateOf(r.entry.finishedAt?.let(::dayOf)) }
    var picking by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(r.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Início: ${start.format(DATE)}", Modifier.weight(1f))
                    TextButton(onClick = { picking = "start" }) { Text("Alterar") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fim: ${finish?.format(DATE) ?: "em andamento"}", Modifier.weight(1f))
                    TextButton(onClick = { picking = "finish" }) { Text(if (finish == null) "Marcar" else "Alterar") }
                }
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Remover do calendário", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // Mantém o horário original quando a data não mudou; data nova = meio-dia local.
                val s = if (start == dayOf(r.entry.startedAt)) r.entry.startedAt else noon(start)
                val f = finish?.let { if (r.entry.finishedAt != null && it == dayOf(r.entry.finishedAt)) r.entry.finishedAt else noon(it) }
                onSave(s, f)
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )

    picking?.let { which ->
        val initial = if (which == "start") start else finish ?: LocalDate.now()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        val d = java.time.Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        if (which == "start") start = d else finish = d
                    }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancelar") } },
        ) { DatePicker(state) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remover do calendário?") },
            text = { Text("Esta leitura sai do calendário e das estatísticas (o progresso da edição não muda).") },
            confirmButton = { TextButton(onClick = onDelete) { Text("Remover", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

private fun noon(d: LocalDate): Long = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun dayCount(n: Long) = if (n == 1L) "1 dia" else "$n dias"

fun formatDuration(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 -> if (ms > 0) "<1 min" else "0 min"
        min < 60 -> "$min min"
        else -> "${min / 60}h ${"%02d".format(min % 60)}min"
    }
}
