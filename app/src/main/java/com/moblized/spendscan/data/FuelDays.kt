package com.moblized.spendscan.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** Every day from [FuelPeriod.first] to [FuelPeriod.last]. */
fun FuelPeriod.days(): List<LocalDate> = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()

/** One week's or month's fuel, for the lists of recent ones on the Fuel page. */
data class FuelStretch(val period: FuelPeriod, val spentCents: Long, val count: Int, val isCurrent: Boolean)

object RecentFuel {
    /**
     * Weeks start on the same day as the Fuel page's own weeks, even while that page goes by the month: the day picked
     * in Settings, or else the day this phone's calendar starts the week on.
     */
    fun startDay(cycle: FuelCycle): DayOfWeek = cycle.start.dayOfWeek

    /** The last [count] weeks, newest first, starting with the one [today] is in. */
    fun weeks(rows: List<FillUpRow>, cycle: FuelCycle, today: LocalDate, count: Int = 8): List<FuelStretch> =
        recent(rows, FuelCycle(FuelReset.WEEK, cycle.startEpochDay).periodOf(today), count)

    /** The last [count] calendar months, newest first, starting with this one. */
    fun months(rows: List<FillUpRow>, today: LocalDate, count: Int = 6): List<FuelStretch> =
        recent(rows, FuelPeriod.month(YearMonth.from(today)), count)

    private fun recent(rows: List<FillUpRow>, now: FuelPeriod, count: Int): List<FuelStretch> = (0 until count).map { back ->
        val period = now.back(back)
        val fills = rows.filter { it.date in period }
        FuelStretch(period, fills.sumOf { it.totalCents }, fills.size, isCurrent = back == 0)
    }
}

/** One day in the day picker, with the fuel bought on it. */
data class FuelDay(
    val date: LocalDate,
    val cents: Long,
    val fillUps: Int,
    /** False for the days of the months either side that fill out the first and last weeks. */
    val inMonth: Boolean,
    /** After today, so it can't be picked. */
    val future: Boolean,
)

/** A row of the day picker: seven days, and what was spent on all of them. */
data class FuelCalendarWeek(val days: List<FuelDay>, val cents: Long) {
    /** The days that can be picked, which is all of them but any still to come. */
    val pickable: List<LocalDate> get() = days.filterNot { it.future }.map { it.date }
}

/** A month to pick days from, a week to a row, with each week starting on [startDay]. */
data class FuelCalendar(
    val month: YearMonth,
    val today: LocalDate,
    val startDay: DayOfWeek,
    val weeks: List<FuelCalendarWeek>,
    /** Only this month's own days, not the ones either side. */
    val monthCents: Long,
) {
    val isCurrent: Boolean get() = YearMonth.from(today) == month

    /** This month's own days that can be picked. */
    val pickable: List<LocalDate> get() = weeks.flatMap { w -> w.days.filter { it.inMonth && !it.future }.map { it.date } }

    companion object {
        fun of(rows: List<FillUpRow>, month: YearMonth, startDay: DayOfWeek, today: LocalDate): FuelCalendar {
            val byDay = rows.groupBy { it.dateEpochDay }
            val end = month.atEndOfMonth()
            val weeks = generateSequence(month.atDay(1).with(TemporalAdjusters.previousOrSame(startDay))) { it.plusWeeks(1) }
                .takeWhile { !it.isAfter(end) }
                .map { start ->
                    val days = (0L until 7L).map { i ->
                        val date = start.plusDays(i)
                        val fills = byDay[date.toEpochDay()].orEmpty()
                        FuelDay(date, fills.sumOf { it.totalCents }, fills.size, inMonth = YearMonth.from(date) == month, future = date.isAfter(today))
                    }
                    FuelCalendarWeek(days, days.sumOf { it.cents })
                }
                .toList()
            val monthCents = rows.filter { YearMonth.from(it.date) == month }.sumOf { it.totalCents }
            return FuelCalendar(month, today, startDay, weeks, monthCents)
        }
    }
}

/** What the days you picked add up to. The days needn't be next to each other. */
data class FuelPick(
    val days: Set<LocalDate>,
    val spentCents: Long,
    val gallonsMilli: Long,
    val averagePriceMilli: Long?,
    /** The fill-ups on those days, newest first. */
    val lines: List<FillUpLine>,
) {
    val first: LocalDate? get() = days.minOrNull()
    val last: LocalDate? get() = days.maxOrNull()
    val count: Int get() = lines.size

    companion object {
        val NONE = FuelPick(emptySet(), 0, 0, null, emptyList())

        fun of(rows: List<FillUpRow>, days: Set<LocalDate>): FuelPick {
            if (days.isEmpty()) return NONE
            val picked = days.map { it.toEpochDay() }.toSet()
            val on = rows.filter { it.dateEpochDay in picked }
            val measured = on.filter { (it.fill.gallonsMilli ?: 0) > 0 }
            val gallons = measured.sumOf { it.fill.gallonsMilli ?: 0 }
            // Mileage runs across every fill-up, not only the ones picked.
            val mileage = FuelSummary.mileage(rows)
            return FuelPick(
                days = days,
                spentCents = on.sumOf { it.totalCents },
                gallonsMilli = gallons,
                averagePriceMilli = FuelUnits.paidPerGallon(measured.sumOf { it.totalCents }, gallons),
                lines = on
                    .sortedWith(compareByDescending<FillUpRow> { it.dateEpochDay }.thenByDescending { it.fill.id })
                    .map { FillUpLine(it, mileage.perFill[it.fill.id]) },
            )
        }

        /** Picks [these], or when they're all picked already, takes them all away. Days still to come are left out. */
        fun toggle(picked: Set<LocalDate>, these: Collection<LocalDate>, today: LocalDate): Set<LocalDate> {
            val days = these.filterNot { it.isAfter(today) }.toSet()
            return when {
                days.isEmpty() -> picked
                picked.containsAll(days) -> picked - days
                else -> picked + days
            }
        }
    }
}
