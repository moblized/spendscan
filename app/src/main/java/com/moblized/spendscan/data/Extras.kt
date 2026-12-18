package com.moblized.spendscan.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.min

/** Which of the extras are switched on in Settings. Turning one off hides it; anything already saved stays. */
data class Extras(
    val business: Boolean = true,
    val bills: Boolean = true,
    val reminders: Boolean = true,
    val splits: Boolean = true,
)

/** How a receipt's money shares out across categories. */
object Splits {
    /**
     * Each split's part goes to its category, and the receipt's own category gets the rest. Categories with nothing
     * are left out, unless that's all there is.
     */
    fun shares(receipt: Receipt, splits: List<ReceiptSplit>): Map<Long, Long> {
        val out = LinkedHashMap<Long, Long>()
        out[receipt.categoryId] = receipt.totalCents - splits.sumOf { it.amountCents }
        splits.forEach { out[it.categoryId] = (out[it.categoryId] ?: 0) + it.amountCents }
        val some = out.filterValues { it != 0L }
        return if (some.isEmpty()) mapOf(receipt.categoryId to receipt.totalCents) else some
    }

    /** What each category got across [receipts], counting splits. */
    fun byCategory(receipts: List<Receipt>, splits: List<ReceiptSplit>): Map<Long, Long> {
        val byReceipt = splits.groupBy { it.receiptId }
        val out = HashMap<Long, Long>()
        for (r in receipts) {
            shares(r, byReceipt[r.id].orEmpty()).forEach { (cat, cents) -> out[cat] = (out[cat] ?: 0) + cents }
        }
        return out
    }

    /** For each receipt with splits, the other categories it counts toward. */
    fun otherCategories(splits: List<ReceiptSplit>): Map<Long, Set<Long>> =
        splits.groupBy { it.receiptId }.mapValues { (_, s) -> s.map { it.categoryId }.toSet() }
}

/** When repeating bills fall, and the receipts they add. */
object Bills {
    /** At most this many months are caught up at once, for an app that wasn't opened in a long time. */
    const val MAX_CATCH_UP = 24

    /** The day [bill] falls on in [month]: its own day, or the last day of a month too short for it. */
    fun dayIn(dayOfMonth: Int, month: YearMonth): LocalDate = month.atDay(min(dayOfMonth.coerceIn(1, 31), month.lengthOfMonth()))

    /** Every day up to [today] that [bill] still has to add a receipt for, oldest first. Never two in one month. */
    fun due(bill: Bill, today: LocalDate): List<LocalDate> {
        val start = LocalDate.ofEpochDay(bill.startEpochDay)
        val last = bill.lastAddedEpochDay?.let(LocalDate::ofEpochDay)
        var month = if (last != null) YearMonth.from(last).plusMonths(1) else YearMonth.from(start)
        val end = YearMonth.from(today)
        val out = ArrayList<LocalDate>()
        while (!month.isAfter(end)) {
            val day = dayIn(bill.dayOfMonth, month)
            if (!day.isBefore(start) && !day.isAfter(today)) out += day
            month = month.plusMonths(1)
        }
        return out.takeLast(MAX_CATCH_UP)
    }

    /** The next day [bill] adds a receipt, after [today]'s if that's already been added. */
    fun next(bill: Bill, today: LocalDate): LocalDate {
        val start = LocalDate.ofEpochDay(bill.startEpochDay)
        val last = bill.lastAddedEpochDay?.let(LocalDate::ofEpochDay)
        var month = YearMonth.from(maxOf(today, start))
        if (last != null && !month.isAfter(YearMonth.from(last))) month = YearMonth.from(last).plusMonths(1)
        while (true) {
            val day = dayIn(bill.dayOfMonth, month)
            if (!day.isBefore(start) && !day.isBefore(today)) return day
            month = month.plusMonths(1)
        }
    }

    /**
     * Where a new bill starts counting from. With [thisMonthToo], this month's is added even if its day has passed;
     * otherwise only from today on.
     */
    fun start(today: LocalDate, thisMonthToo: Boolean): LocalDate = if (thisMonthToo) today.withDayOfMonth(1) else today

    /** Whether this month's day for a new bill has already gone by, so there's a choice to make about it. */
    fun thisMonthsHasPassed(dayOfMonth: Int, today: LocalDate): Boolean = dayIn(dayOfMonth, YearMonth.from(today)).isBefore(today)

    fun receipt(bill: Bill, day: LocalDate, now: Long): Receipt = Receipt(
        store = bill.name,
        dateEpochDay = day.toEpochDay(),
        totalCents = bill.amountCents,
        categoryId = bill.categoryId,
        createdAt = now,
        business = bill.business,
        billId = bill.id,
    )
}

enum class ReminderKind { RETURN, WARRANTY }

/** A return or warranty date coming up. */
data class Reminder(val receiptId: Long, val store: String, val kind: ReminderKind, val day: LocalDate, val daysLeft: Int)

object Reminders {
    /** How many days ahead a notification goes out. */
    const val RETURN_NOTICE = 3
    const val WARRANTY_NOTICE = 30

    /** How far ahead the Month page shows what's coming up. */
    const val RETURN_SHOWN = 14
    const val WARRANTY_SHOWN = 30

    /** Dates from today to [returnDays] or [warrantyDays] ahead, soonest first. */
    fun upcoming(receipts: List<Receipt>, today: LocalDate, returnDays: Int, warrantyDays: Int): List<Reminder> {
        val out = ArrayList<Reminder>()
        for (r in receipts) {
            r.returnBy?.let { day ->
                val left = ChronoUnit.DAYS.between(today, day).toInt()
                if (left in 0..returnDays) out += Reminder(r.id, r.store, ReminderKind.RETURN, day, left)
            }
            r.warrantyUntil?.let { day ->
                val left = ChronoUnit.DAYS.between(today, day).toInt()
                if (left in 0..warrantyDays) out += Reminder(r.id, r.store, ReminderKind.WARRANTY, day, left)
            }
        }
        return out.sortedWith(compareBy({ it.day }, { it.kind }, { it.receiptId }))
    }

    /** The ones worth a notification today. */
    fun toNotify(receipts: List<Receipt>, today: LocalDate): List<Reminder> = upcoming(receipts, today, RETURN_NOTICE, WARRANTY_NOTICE)

    /** "today", "tomorrow" or "in 3 days". */
    fun whenText(daysLeft: Int): String = when (daysLeft) {
        0 -> "today"
        1 -> "tomorrow"
        else -> "in $daysLeft days"
    }

    /** A key for having already sent a notification about this date, so it goes once. Changing the date sends a new one. */
    fun key(r: Reminder): String = "${r.kind.name.lowercase()}-${r.receiptId}-${r.day.toEpochDay()}"
}
