package com.moblized.spendscan.data

import com.moblized.spendscan.export.Csv
import com.moblized.spendscan.ui.billDay
import com.moblized.spendscan.ui.billFrom
import com.moblized.spendscan.ui.billLabel
import com.moblized.spendscan.ui.billNext
import com.moblized.spendscan.ui.businessLine
import com.moblized.spendscan.ui.dateLine
import com.moblized.spendscan.ui.ordinal
import com.moblized.spendscan.ui.reminderLine
import com.moblized.spendscan.ui.reminderText
import com.moblized.spendscan.ui.reminderTitle
import com.moblized.spendscan.ui.reminderWhen
import com.moblized.spendscan.ui.splitRestText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Business expenses, repeating bills, return and warranty dates, and split receipts. */
class ExtrasTest {
    private val today = LocalDate.of(2026, 12, 18)
    private val cats = listOf(
        Category(id = 1, name = "Groceries", budgetCents = 50_000),
        Category(id = 2, name = "Home"),
        Category(id = 3, name = "Health"),
        Category(id = 9, name = "Other", fixed = true),
    )

    private fun receipt(id: Long, total: Long, category: Long = 1, day: LocalDate = today, store: String = "Walmart") =
        Receipt(id = id, store = store, dateEpochDay = day.toEpochDay(), totalCents = total, categoryId = category)

    /** Money as this computer writes it: plain test runs have no currency sign for the default locale. */
    private fun m(cents: Long) = Money.format(cents)

    private fun split(receiptId: Long, category: Long, cents: Long) = ReceiptSplit(receiptId = receiptId, categoryId = category, amountCents = cents)

    // Splits

    @Test
    fun aSplitSharesOutTheTotal() {
        val r = receipt(1, 8_420)
        assertEquals(mapOf(1L to 8_420L), Splits.shares(r, emptyList()))
        assertEquals(mapOf(1L to 5_420L, 2L to 2_200L, 3L to 800L), Splits.shares(r, listOf(split(1, 2, 2_200), split(1, 3, 800))))
        // Two parts for one category add up, and a category with nothing left drops out.
        assertEquals(mapOf(2L to 8_420L), Splits.shares(r, listOf(split(1, 2, 8_000), split(1, 2, 420))))
        // A receipt for nothing still counts somewhere.
        assertEquals(mapOf(1L to 0L), Splits.shares(receipt(2, 0), emptyList()))
    }

    @Test
    fun categoriesCountTheirSplitParts() {
        val receipts = listOf(receipt(1, 8_420), receipt(2, 1_500, category = 2))
        val splits = listOf(split(1, 2, 2_200), split(1, 3, 800))
        assertEquals(mapOf(1L to 5_420L, 2L to 3_700L, 3L to 800L), Splits.byCategory(receipts, splits))
        assertEquals(mapOf(1L to setOf(2L, 3L)), Splits.otherCategories(splits))

        val s = MonthSummary.of(YearMonth.from(today), receipts, emptyList(), cats, null, today, splits)
        val lines = s.categories.associate { it.category.name to (it.spentCents to it.receipts) }
        assertEquals(5_420L to 1, lines["Groceries"])
        assertEquals(3_700L to 2, lines["Home"])
        assertEquals(800L to 1, lines["Health"])
        // The month's total is the same either way.
        assertEquals(9_920L, s.totalCents)
    }

    @Test
    fun aSplitReceiptShowsUnderEachOfItsCategories() {
        val row = ReceiptRow(receipt(1, 8_420), 0)
        val others = mapOf(1L to setOf(2L))
        assertTrue(ReceiptFilter(categoryId = 1).matches(row, emptySet(), others))
        assertTrue(ReceiptFilter(categoryId = 2).matches(row, emptySet(), others))
        assertFalse(ReceiptFilter(categoryId = 3).matches(row, emptySet(), others))
        assertFalse(ReceiptFilter(categoryId = 2).matches(row, emptySet()))
    }

    @Test
    fun aDraftsSplitMustFitTheTotal() {
        val d = Draft(date = today, store = "Walmart", totalText = "84.20", categoryId = 1)
        assertEquals(8_420L, d.restCents)
        val split = d.copy(splits = listOf(DraftSplit(0, 2, "22.00"), DraftSplit(1, 3, "")))
        assertEquals(2_200L, split.splitCents)
        assertEquals(6_220L, split.restCents)
        assertTrue(split.canSave)
        // A part with no amount isn't saved.
        assertEquals(listOf(2L to 2_200L), split.toSplits().map { it.categoryId to it.amountCents })

        val tooBig = d.copy(splits = listOf(DraftSplit(0, 2, "90.00")))
        assertTrue(tooBig.splitTooBig)
        assertFalse(tooBig.canSave)
        // Exactly the total leaves nothing for the receipt's own category, which is fine.
        assertTrue(d.copy(splits = listOf(DraftSplit(0, 2, "84.20"))).canSave)
    }

    @Test
    fun businessDatesAndSplitsSurviveAnEdit() {
        val saved = receipt(5, 8_420).copy(
            business = true,
            returnByEpochDay = today.plusDays(30).toEpochDay(),
            warrantyUntilEpochDay = today.plusYears(1).toEpochDay(),
            billId = 3,
        )
        val d = Draft.fromSaved(saved, emptyList(), splits = listOf(split(5, 2, 2_200)))
        assertTrue(d.business)
        assertEquals(today.plusDays(30), d.returnBy)
        assertEquals(today.plusYears(1), d.warrantyUntil)
        assertEquals(listOf("22.00"), d.splits.map { it.amountText })
        val again = d.toReceipt(now = 1)
        assertEquals(saved.business, again.business)
        assertEquals(saved.returnByEpochDay, again.returnByEpochDay)
        assertEquals(saved.warrantyUntilEpochDay, again.warrantyUntilEpochDay)
        assertEquals(3L, again.billId)
        assertEquals(listOf(2_200L), d.toSplits().map { it.amountCents })
    }

    // Business

    @Test
    fun businessIsTotalledAndFiltered() {
        val receipts = listOf(receipt(1, 3_000).copy(business = true), receipt(2, 1_200))
        assertEquals(3_000L, MonthSummary.of(YearMonth.from(today), receipts, emptyList(), cats, null, today).businessCents)
        val filter = ReceiptFilter(business = true)
        assertFalse(filter.isEmpty)
        assertEquals(listOf(1L), receipts.map { ReceiptRow(it, 0) }.filter { filter.matches(it, emptySet()) }.map { it.receipt.id })
        assertEquals("${m(3_000)} this month, ${m(124_000)} so far in 2026", businessLine(3_000, 124_000, 2026, true))
        assertEquals("${m(0)} this month, ${m(50_000)} in 2025", businessLine(0, 50_000, 2025, false))
    }

    @Test
    fun theCsvHasBusinessSplitsAndDates() {
        val r = receipt(1, 8_420).copy(business = true, returnByEpochDay = today.plusDays(30).toEpochDay())
        val rows = Csv.receipts(listOf(r), cats, listOf(split(1, 2, 2_200), split(1, 3, 800))).trim().split("\r\n")
        assertEquals("2026-12-18,Walmart,Groceries,84.20,,,,,,,yes,Home 22.00; Health 8.00,2027-01-17,", rows[1])

        val fill = FillUpRow(FillUp(id = 1, receiptId = 7, gallonsMilli = 22_400, odometer = 51_233), "Shell", today.toEpochDay(), 8_211)
        val business = Csv.business(
            listOf(r.copy(id = 7, store = "Shell", categoryId = 9, totalCents = 8_211), receipt(8, 500), r.copy(id = 6, dateEpochDay = today.minusDays(3).toEpochDay())),
            cats,
            listOf(fill),
        ).trim().split("\r\n")
        assertEquals("Date,Store,Category,Total,Subtotal,Tax,Tip,Paid with,Note,Gallons,Odometer", business[0])
        // Only business ones, oldest first, with the fill-up's gallons and odometer.
        assertEquals(3, business.size)
        assertTrue(business[1].startsWith("2026-12-15,Walmart"))
        assertEquals("2026-12-18,Shell,Other,82.11,,,,,,22.400,51233", business[2])
    }

    // Bills

    private fun bill(day: Int, start: LocalDate = LocalDate.of(2026, 9, 1), last: LocalDate? = null) =
        Bill(id = 4, name = "Rent", amountCents = 120_000, categoryId = 2, dayOfMonth = day, startEpochDay = start.toEpochDay(), lastAddedEpochDay = last?.toEpochDay())

    @Test
    fun aBillFallsOnTheLastDayOfAShortMonth() {
        assertEquals(LocalDate.of(2027, 2, 28), Bills.dayIn(31, YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2028, 2, 29), Bills.dayIn(30, YearMonth.of(2028, 2)))
        assertEquals(LocalDate.of(2026, 12, 31), Bills.dayIn(31, YearMonth.of(2026, 12)))
    }

    @Test
    fun billsCatchUpOnMonthsMissed() {
        // Started in September and never opened since: September to December's.
        assertEquals(
            listOf(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1)),
            Bills.due(bill(1), today),
        )
        // Already added through November: just December's.
        assertEquals(listOf(LocalDate.of(2026, 12, 1)), Bills.due(bill(1, last = LocalDate.of(2026, 11, 1)), today))
        // Already added this month: nothing.
        assertEquals(emptyList<LocalDate>(), Bills.due(bill(1, last = LocalDate.of(2026, 12, 1)), today))
        // This month's day hasn't come yet.
        assertEquals(emptyList<LocalDate>(), Bills.due(bill(20, last = LocalDate.of(2026, 11, 20)), today))
        assertEquals(listOf(today), Bills.due(bill(18, last = LocalDate.of(2026, 11, 18)), today))
        // A day changed after this month's went in doesn't add a second one this month.
        assertEquals(emptyList<LocalDate>(), Bills.due(bill(15, last = LocalDate.of(2026, 12, 1)), today))
        // Never more than two years at once.
        assertEquals(Bills.MAX_CATCH_UP, Bills.due(bill(1, start = LocalDate.of(2020, 1, 1)), today).size)
    }

    @Test
    fun aNewBillStartsTodayOrWithThisMonth() {
        // Its day has passed this month: start next month, or add this month's too.
        assertTrue(Bills.thisMonthsHasPassed(1, today))
        assertFalse(Bills.thisMonthsHasPassed(18, today))
        assertEquals(emptyList<LocalDate>(), Bills.due(bill(1, start = Bills.start(today, thisMonthToo = false)), today))
        assertEquals(listOf(LocalDate.of(2026, 12, 1)), Bills.due(bill(1, start = Bills.start(today, thisMonthToo = true)), today))
        // Its day is today: it goes in now.
        assertEquals(listOf(today), Bills.due(bill(18, start = Bills.start(today, thisMonthToo = false)), today))
    }

    @Test
    fun theNextBillDay() {
        assertEquals(LocalDate.of(2027, 1, 1), Bills.next(bill(1, last = LocalDate.of(2026, 12, 1)), today))
        assertEquals(LocalDate.of(2026, 12, 20), Bills.next(bill(20, last = LocalDate.of(2026, 11, 20)), today))
        assertEquals(LocalDate.of(2027, 1, 18), Bills.next(bill(18, last = today), today))
        assertEquals(LocalDate.of(2026, 12, 31), Bills.next(bill(31, last = LocalDate.of(2026, 11, 30)), today))
    }

    @Test
    fun aBillMakesAReceipt() {
        val r = Bills.receipt(bill(1).copy(business = true), LocalDate.of(2026, 12, 1), now = 5)
        assertEquals("Rent", r.store)
        assertEquals(120_000L, r.totalCents)
        assertEquals(2L, r.categoryId)
        assertEquals(4L, r.billId)
        assertTrue(r.business)
        assertEquals("", r.photos)
    }

    @Test
    fun theBillFormChecksWhatsTyped() {
        assertEquals(
            Bill(id = 0, name = "Rent", amountCents = 120_000, categoryId = 2, dayOfMonth = 1, startEpochDay = 0),
            billFrom(0, " Rent ", "1200", "1", 2, false),
        )
        assertNull(billFrom(0, "", "1200", "1", 2, false))
        assertNull(billFrom(0, "Rent", "0", "1", 2, false))
        assertNull(billFrom(0, "Rent", "1200", "32", 2, false))
        assertNull(billFrom(0, "Rent", "1200", "1", null, false))
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "31st"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 31).map(::ordinal))
        assertEquals("On the 1st of each month", billDay(1))
        assertEquals("On the 31st, or the last day of a shorter month", billDay(31))
        assertEquals("Rent, on the 1st", billLabel(bill(1)))
        assertEquals("Next on Jan 1, for ${m(120_000)}.", billNext(bill(1, last = LocalDate.of(2026, 12, 1)), today))
    }

    // Return and warranty dates

    @Test
    fun remindersComeUpInTime() {
        val receipts = listOf(
            receipt(1, 100, store = "Best Buy").copy(returnByEpochDay = today.plusDays(3).toEpochDay()),
            receipt(2, 100, store = "Target").copy(returnByEpochDay = today.plusDays(10).toEpochDay()),
            receipt(3, 100, store = "Costco").copy(warrantyUntilEpochDay = today.plusDays(30).toEpochDay()),
            receipt(4, 100, store = "Gone").copy(returnByEpochDay = today.minusDays(1).toEpochDay()),
        )
        // Notifications: a return 3 days out, and a warranty a month out.
        assertEquals(listOf(1L to ReminderKind.RETURN, 3L to ReminderKind.WARRANTY), Reminders.toNotify(receipts, today).map { it.receiptId to it.kind })
        // The Month page shows two weeks of returns.
        assertEquals(listOf("Best Buy", "Target", "Costco"), Reminders.upcoming(receipts, today, 14, 30).map { it.store })
        // Each date has its own key, so changing it sends a new reminder.
        val r = Reminders.toNotify(receipts, today).first()
        assertEquals("return-1-${today.plusDays(3).toEpochDay()}", Reminders.key(r))
    }

    @Test
    fun remindersSayWhatsDue() {
        val ret = Reminder(1, "Best Buy", ReminderKind.RETURN, LocalDate.of(2026, 12, 21), 3)
        assertEquals("Return Best Buy by Mon, Dec 21", reminderTitle(ret))
        assertEquals("The last day to take it back is in 3 days. Tap to see the receipt.", reminderText(ret))
        assertEquals("Return Best Buy", reminderLine(ret))
        assertEquals("Dec 21", reminderWhen(ret))
        assertEquals("Tomorrow", reminderWhen(ret.copy(daysLeft = 1)))
        assertEquals("Today", reminderWhen(ret.copy(daysLeft = 0)))
        val warranty = Reminder(3, "Costco", ReminderKind.WARRANTY, LocalDate.of(2027, 1, 17), 30)
        assertEquals("Costco warranty ends Sun, Jan 17", reminderTitle(warranty))
        assertEquals("The warranty runs out in 30 days. Tap to see the receipt.", reminderText(warranty))
        assertEquals("Return by Mon, Dec 21, in 3 days", dateLine("Return by", LocalDate.of(2026, 12, 21), today))
        assertEquals("Return by Fri, Dec 18, today", dateLine("Return by", today, today))
        assertEquals("Return by Thu, Dec 17, passed", dateLine("Return by", today.minusDays(1), today))
        assertEquals("Return by Sun, Jan 17, 2027, in 30 days", dateLine("Return by", today.plusDays(30), today))
        assertEquals("Warranty until Sat, Dec 18, 2027", dateLine("Warranty until", today.plusYears(1), today))
        assertEquals("Groceries gets the rest: ${m(6_220)}", splitRestText("Groceries", 6_220))
        assertEquals("The parts come to ${m(580)} more than the total.", splitRestText("Groceries", -580))
    }
}
