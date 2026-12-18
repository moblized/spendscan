package com.moblized.spendscan.ui

import com.moblized.spendscan.data.Bill
import com.moblized.spendscan.data.Bills
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.data.Reminder
import com.moblized.spendscan.data.ReminderKind
import com.moblized.spendscan.data.Reminders
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

// Wording for business expenses, bills, return and warranty dates, and splits.

/** "Return Walmart by Fri, Dec 20" or "Walmart warranty ends Fri, Jan 16". */
fun reminderTitle(r: Reminder): String = when (r.kind) {
    ReminderKind.RETURN -> "Return ${r.store} by ${r.day.withWeekday()}"
    ReminderKind.WARRANTY -> "${r.store} warranty ends ${r.day.withWeekday()}"
}

/** The notification's second line. */
fun reminderText(r: Reminder): String = when (r.kind) {
    ReminderKind.RETURN -> "The last day to take it back is ${Reminders.whenText(r.daysLeft)}. Tap to see the receipt."
    ReminderKind.WARRANTY -> "The warranty runs out ${Reminders.whenText(r.daysLeft)}. Tap to see the receipt."
}

/** On the Month page: "Return Walmart", with when beside it. */
fun reminderLine(r: Reminder): String = when (r.kind) {
    ReminderKind.RETURN -> "Return ${r.store}"
    ReminderKind.WARRANTY -> "${r.store} warranty"
}

fun reminderWhen(r: Reminder): String = if (r.daysLeft <= 1) Reminders.whenText(r.daysLeft).replaceFirstChar { it.uppercase() } else r.day.short()

private val WEEKDAY_DATE_YEAR = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

/**
 * On a receipt: "Return by Fri, Dec 20, in 3 days", "Return by Fri, Nov 20, passed", or for a date far off, like most
 * warranties, just "Warranty until Sat, Dec 18, 2027".
 */
fun dateLine(label: String, day: LocalDate, today: LocalDate): String {
    val left = ChronoUnit.DAYS.between(today, day).toInt()
    val date = if (day.year == today.year) day.withWeekday() else day.format(WEEKDAY_DATE_YEAR)
    return when {
        left < 0 -> "$label $date, passed"
        left <= 60 -> "$label $date, ${Reminders.whenText(left)}"
        else -> "$label $date"
    }
}

/** "On the 1st of each month", allowing for months too short for the 31st. */
fun billDay(dayOfMonth: Int): String =
    if (dayOfMonth >= 29) "On the ${ordinal(dayOfMonth)}, or the last day of a shorter month" else "On the ${ordinal(dayOfMonth)} of each month"

/** In the Settings list: "Rent, on the 1st". */
fun billLabel(bill: Bill): String = "${bill.name}, on the ${ordinal(bill.dayOfMonth)}"

/** "Next on Jan 1, for $1,200.00." */
fun billNext(bill: Bill, today: LocalDate): String = "Next on ${Bills.next(bill, today).short()}, for ${Money.format(bill.amountCents)}."

/** Under a split: "Groceries gets the rest: $42.10" or what's wrong. */
fun splitRestText(categoryName: String, restCents: Long?): String = when {
    restCents == null -> "Add the total, and $categoryName gets what the parts don't."
    restCents < 0 -> "The parts come to ${Money.format(-restCents)} more than the total."
    else -> "$categoryName gets the rest: ${Money.format(restCents)}"
}

/** On the Month page: "$84.20 this month, $1,240.00 in 2026". */
fun businessLine(monthCents: Long, yearCents: Long, year: Int, isCurrentYear: Boolean): String =
    "${Money.format(monthCents)} this month, ${Money.format(yearCents)} ${if (isCurrentYear) "so far in" else "in"} $year"
