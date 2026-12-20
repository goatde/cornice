package dev.cornice.launcher.focus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** I minuti di studio di ogni giorno. Finiscono anche nel file di configurazione. */
data class StudyLog(val days: Map<LocalDate, Int> = emptyMap()) {

    fun on(day: LocalDate): Int = days[day] ?: 0

    /** Gli ultimi sette giorni, oggi compreso. */
    fun week(today: LocalDate): Int = (0L..6L).sumOf { on(today.minusDays(it)) }

    val total: Int get() = days.values.sum()

    /** I giorni di studio consecutivi. Oggi, se ancora vuoto, non interrompe la serie. */
    fun streak(today: LocalDate): Int =
        generateSequence(if (on(today) > 0) today else today.minusDays(1)) { it.minusDays(1) }
            .takeWhile { on(it) > 0 }.count()

    fun add(day: LocalDate, minutes: Int): StudyLog =
        if (minutes <= 0) this else StudyLog(days + (day to on(day) + minutes))

    /** Per ogni giorno vale il totale più alto: ripristinare due volte lo stesso file non raddoppia nulla. */
    fun merge(other: StudyLog): StudyLog =
        StudyLog((days.keys + other.days.keys).associateWith { maxOf(on(it), other.on(it)) })

    /** Formato "2026-12-19=75;2026-12-20=50". */
    fun format(): String = days.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }

    companion object {
        /** Le voci illeggibili si saltano: un giorno rovinato non fa perdere gli altri. */
        fun parse(text: String): StudyLog = of(
            text.split(';').mapNotNull { item ->
                val parts = item.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                parts[0] to (parts[1].toIntOrNull() ?: return@mapNotNull null)
            },
        )

        fun of(entries: List<Pair<String, Int>>): StudyLog = StudyLog(
            entries.mapNotNull { (day, minutes) ->
                try {
                    if (minutes > 0) LocalDate.parse(day) to minutes else null
                } catch (_: DateTimeParseException) {
                    null
                }
            }.toMap(),
        )
    }
}

/** L'intensità nel grafico, da 0 a 4: mezz'ora, un'ora e due ore fanno da soglie. */
fun studyLevel(minutes: Int): Int = when {
    minutes <= 0 -> 0
    minutes < 30 -> 1
    minutes < 60 -> 2
    minutes < 120 -> 3
    else -> 4
}

fun dayOf(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
