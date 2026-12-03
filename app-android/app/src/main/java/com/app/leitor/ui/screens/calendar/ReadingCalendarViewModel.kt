package com.app.leitor.ui.screens.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.app.leitor.data.local.datastore.AppPreferences
import com.app.leitor.data.local.datastore.FolderKind
import com.app.leitor.data.local.db.dao.HistoryDao
import com.app.leitor.data.local.db.dao.HistoryRow
import com.app.leitor.data.local.db.dao.ReadingDayDao
import com.app.leitor.data.repository.ReadingHistoryRepository
import com.app.leitor.data.repository.ReadingHistoryRepository.Companion.dayOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/** Um dia no calendário: tempo/páginas somados (todas as edições e aparelhos) e o que foi lido/concluído. */
data class DayInfo(
    val activeMs: Long = 0L,
    val pages: Int = 0,
    /** Títulos lidos no dia com o tempo de cada um. */
    val reads: List<Pair<String, Long>> = emptyList(),
    val finished: List<HistoryRow> = emptyList(),
)

data class YearStats(
    val finished: Int = 0,
    val totalMs: Long = 0L,
    val daysWithReading: Int = 0,
    val pages: Int = 0,
    /** Média de dias entre começar e terminar (leituras concluídas no ano). */
    val avgDaysPerRead: Double? = null,
    val fastest: HistoryRow? = null,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
)

data class CalendarUi(
    val isBooks: Boolean = false,
    val year: Int = LocalDate.now().year,
    val month: YearMonth = YearMonth.now(),
    val selectedDay: LocalDate? = null,
    val stats: YearStats = YearStats(),
    val perMonth: IntArray = IntArray(12),
    val days: Map<LocalDate, DayInfo> = emptyMap(),
    val finishedInYear: List<HistoryRow> = emptyList(),
    val inProgress: List<HistoryRow> = emptyList(),
    val loaded: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReadingCalendarViewModel @Inject constructor(
    prefs: AppPreferences,
    historyDao: HistoryDao,
    dayDao: ReadingDayDao,
    private val history: ReadingHistoryRepository,
) : ViewModel() {
    private val month = MutableStateFlow(YearMonth.now())
    private val selected = MutableStateFlow<LocalDate?>(LocalDate.now())

    private val rows = prefs.module.flatMapLatest { kind ->
        combine(historyDao.observeByKind(kind), dayDao.observeByKind(kind)) { h, d -> Triple(kind, h, d) }
    }

    val ui: StateFlow<CalendarUi> = combine(rows, month, selected) { (kind, hist, dayRows), ym, sel ->
        val titles = hist.associate { it.entry.fileId to it.entry.title }
        // Dias: soma de todos os aparelhos/edições.
        val byDay = HashMap<LocalDate, DayInfo>()
        dayRows.groupBy { LocalDate.parse(it.day) }.forEach { (date, list) ->
            val reads = list.groupBy { it.fileId }
                .map { (fid, l) -> (titles[fid] ?: "Edição") to l.sumOf { it.activeMs } }
                .sortedByDescending { it.second }
            byDay[date] = DayInfo(list.sumOf { it.activeMs }, list.sumOf { it.pages }, reads)
        }
        val finishedAll = hist.filter { it.entry.finishedAt != null }
        finishedAll.groupBy { dayOf(it.entry.finishedAt!!) }.forEach { (date, list) ->
            byDay[date] = (byDay[date] ?: DayInfo()).copy(finished = list)
        }

        val year = ym.year
        val finishedYear = finishedAll.filter { dayOf(it.entry.finishedAt!!).year == year }
            .sortedByDescending { it.entry.finishedAt }
        val perMonth = IntArray(12).also { arr -> finishedYear.forEach { arr[dayOf(it.entry.finishedAt!!).monthValue - 1]++ } }
        val yearDays = byDay.filterKeys { it.year == year }
        val readDays = byDay.filterValues { it.activeMs > 0 || it.pages > 0 }.keys.sorted()
        val durations = finishedYear.map { daysBetween(it) }

        CalendarUi(
            isBooks = kind == FolderKind.BOOKS,
            year = year,
            month = ym,
            selectedDay = sel,
            stats = YearStats(
                finished = finishedYear.size,
                totalMs = yearDays.values.sumOf { it.activeMs },
                daysWithReading = yearDays.count { it.value.activeMs > 0 || it.value.pages > 0 },
                pages = yearDays.values.sumOf { it.pages },
                avgDaysPerRead = durations.takeIf { it.isNotEmpty() }?.average(),
                fastest = finishedYear.minByOrNull { daysBetween(it) },
                currentStreak = currentStreak(readDays.toSet()),
                longestStreak = longestStreak(readDays),
            ),
            perMonth = perMonth,
            days = byDay,
            finishedInYear = finishedYear,
            inProgress = hist.filter { it.entry.finishedAt == null },
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CalendarUi())

    fun previousMonth() { month.value = month.value.minusMonths(1); selected.value = null }
    fun nextMonth() { month.value = month.value.plusMonths(1); selected.value = null }
    fun previousYear() { month.value = month.value.minusYears(1); selected.value = null }
    fun nextYear() { month.value = month.value.plusYears(1); selected.value = null }
    fun showMonth(m: Int) { month.value = YearMonth.of(month.value.year, m); selected.value = null }
    fun selectDay(d: LocalDate) { selected.value = if (selected.value == d) null else d }

    fun delete(row: HistoryRow) = viewModelScope.launch { history.deleteEntry(row.entry.id) }

    fun updateDates(row: HistoryRow, start: Long, finish: Long?) =
        viewModelScope.launch { history.updateDates(row.entry.id, start, finish) }

    companion object {
        /** Dias de leitura contando o primeiro e o último (terminou no mesmo dia = 1). */
        fun daysBetween(r: HistoryRow): Long {
            val end = r.entry.finishedAt ?: System.currentTimeMillis()
            return ChronoUnit.DAYS.between(dayOf(r.entry.startedAt), dayOf(end)) + 1
        }

        private fun currentStreak(days: Set<LocalDate>): Int {
            var d = LocalDate.now()
            if (d !in days) d = d.minusDays(1) // ainda não leu hoje: vale a sequência até ontem
            var n = 0
            while (d in days) { n++; d = d.minusDays(1) }
            return n
        }

        private fun longestStreak(sorted: List<LocalDate>): Int {
            var best = 0
            var run = 0
            var prev: LocalDate? = null
            for (d in sorted) {
                run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
                best = maxOf(best, run)
                prev = d
            }
            return best
        }
    }
}
