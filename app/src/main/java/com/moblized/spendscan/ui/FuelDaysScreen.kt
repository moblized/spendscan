package com.moblized.spendscan.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moblized.spendscan.R
import com.moblized.spendscan.data.FuelCalendar
import com.moblized.spendscan.data.FuelCalendarWeek
import com.moblized.spendscan.data.FuelDay
import com.moblized.spendscan.data.FuelPick
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.ui.theme.LocalSlip
import com.moblized.spendscan.ui.theme.Type
import java.time.LocalDate
import java.util.Locale
import java.time.format.TextStyle as DateStyle

/**
 * Adds up the fuel on whichever days you pick, a month at a time, with what each week came to down the side. Picked
 * days stay picked when you change month, so a stretch can run across two.
 */
@Composable
fun FuelDaysScreen(
    calendar: FuelCalendar,
    pick: FuelPick,
    onToggle: (List<LocalDate>) -> Unit,
    onMonth: (Long) -> Unit,
    onClear: () -> Unit,
    onOpen: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalSlip.current
    Column(modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            CounterIcon(R.drawable.ic_back, "Back", onBack)
            Text("Add up fuel", style = Type.lead, color = c.onCounter, modifier = Modifier.weight(1f))
            if (pick.days.isNotEmpty()) {
                Text(
                    "Clear",
                    style = Type.body,
                    color = c.onCounterMuted,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onClear).padding(horizontal = 6.dp, vertical = 10.dp),
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 16.dp),
        ) {
            item { SlipEdge(top = true) }
            item { PickTotals(pick, calendar.today) }
            item { DayPicker(calendar, pick.days, onToggle, onMonth) }
            if (pick.lines.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().background(c.paper).padding(horizontal = 20.dp)) {
                        SlipRule()
                        Text("On the days you picked", style = Type.small, color = c.ink)
                    }
                }
                items(pick.lines, key = { it.row.fill.id }) { line -> FillUpEntry(line) { onOpen(line.row.fill.receiptId) } }
            }
            item { Spacer(Modifier.fillMaxWidth().height(14.dp).background(c.paper)) }
            item { SlipEdge(top = false) }
        }
    }
}

@Composable
private fun PickTotals(pick: FuelPick, today: LocalDate) {
    val c = LocalSlip.current
    Column(Modifier.fillMaxWidth().background(c.paper).padding(horizontal = 20.dp).padding(top = 16.dp)) {
        Text(pickTitle(pick, today), style = Type.body, color = c.inkFaded, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        BasicText(
            Money.format(pick.spentCents),
            style = Type.figure.copy(color = if (pick.days.isEmpty()) c.inkFaded else c.ink, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 26.sp, maxFontSize = 56.sp, stepSize = 2.sp),
            modifier = Modifier.fillMaxWidth().testTag("pick total"),
        )
        pickDetails(pick)?.let {
            Text(it, style = Type.small, color = c.inkFaded, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        SlipRule()
    }
}

private val WEEK_COLUMN = 70.dp
private val CELL_HEIGHT = 50.dp

/** The month's days in rows of seven, each row's total on the right, and the month's under them. */
@Composable
private fun DayPicker(cal: FuelCalendar, picked: Set<LocalDate>, onToggle: (List<LocalDate>) -> Unit, onMonth: (Long) -> Unit) {
    val c = LocalSlip.current
    Column(Modifier.fillMaxWidth().background(c.paper).padding(horizontal = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PaperIcon(R.drawable.ic_back, "Previous month", { onMonth(-1) })
            Text(cal.month.withYear(), style = Type.strong, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            PaperIcon(R.drawable.ic_forward, "Next month", { onMonth(1) }, enabled = !cal.isCurrent)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            cal.weeks.first().days.forEach { d ->
                Text(
                    d.date.dayOfWeek.getDisplayName(DateStyle.SHORT, Locale.getDefault()),
                    style = Type.small,
                    color = c.inkFaded,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
            Text("Week", style = Type.small, color = c.inkFaded, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(WEEK_COLUMN).padding(end = 6.dp))
        }
        cal.weeks.forEach { week -> WeekRow(week, cal.today, picked, onToggle) }

        val monthDays = cal.pickable
        val wholeMonth = monthDays.isNotEmpty() && picked.containsAll(monthDays)
        val ink = if (wholeMonth) c.onHighlighter else c.ink
        Spacer(Modifier.height(6.dp))
        LeaderRow(
            "All of ${cal.month.name()}",
            Money.format(cal.monthCents),
            Modifier
                .background(if (wholeMonth) c.highlighter else Color.Transparent, RoundedCornerShape(4.dp))
                .toggleable(value = wholeMonth, enabled = monthDays.isNotEmpty(), role = Role.Checkbox, onValueChange = { onToggle(monthDays) })
                .testTag("month ${cal.month}")
                .padding(horizontal = 8.dp, vertical = 8.dp),
            style = Type.strong,
            labelColor = ink,
            amountColor = ink,
        )
        Text(PICK_HINT, style = Type.small, color = c.inkFaded, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

@Composable
private fun WeekRow(week: FuelCalendarWeek, today: LocalDate, picked: Set<LocalDate>, onToggle: (List<LocalDate>) -> Unit) {
    val c = LocalSlip.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        week.days.forEach { d ->
            DayCell(d, picked = d.date in picked, isToday = d.date == today, onClick = { onToggle(listOf(d.date)) }, modifier = Modifier.weight(1f))
        }
        // The week's total doubles as the way to pick the whole week.
        val days = week.pickable
        val whole = days.isNotEmpty() && picked.containsAll(days)
        val first = week.days.first().date
        Box(
            Modifier
                .width(WEEK_COLUMN)
                .height(CELL_HEIGHT)
                .padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
                .background(if (whole) c.highlighter else Color.Transparent, RoundedCornerShape(4.dp))
                .toggleable(value = whole, enabled = days.isNotEmpty(), role = Role.Checkbox, onValueChange = { onToggle(days) })
                .semantics { contentDescription = "Week of ${first.short()}, ${Money.format(week.cents)}" }
                .testTag("week $first")
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val ink = when {
                whole -> c.onHighlighter
                week.cents > 0 -> c.ink
                else -> c.inkFaded
            }
            BasicText(
                if (week.cents > 0) Money.format(week.cents) else "–",
                style = Type.small.copy(
                    color = ink,
                    textAlign = TextAlign.End,
                    fontWeight = if (week.cents > 0) FontWeight.Bold else FontWeight.Normal,
                ),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.5.sp, stepSize = 0.5.sp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * A day with fill-ups is shaded and shows what was spent, to the nearest dollar. Picked days get the highlighter and
 * today has a box around it. Days still to come can't be picked.
 */
@Composable
private fun DayCell(d: FuelDay, picked: Boolean, isToday: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalSlip.current
    val shape = RoundedCornerShape(4.dp)
    val ink = when {
        picked -> c.onHighlighter
        d.future -> c.inkFaded.copy(alpha = 0.35f)
        !d.inMonth -> c.inkFaded
        else -> c.ink
    }
    val description = d.date.withWeekday() + if (d.cents > 0) ", ${Money.format(d.cents)}" else ", no fill-ups"
    Column(
        modifier
            .height(CELL_HEIGHT)
            .padding(2.dp)
            // The same modifiers every time, only their colors change, so a tap is never lost while the cell changes.
            .background(
                when {
                    picked -> c.highlighter
                    d.cents > 0 -> c.paperShade
                    else -> Color.Transparent
                },
                shape,
            )
            .border(1.dp, if (isToday && !picked) c.ink else Color.Transparent, shape)
            .toggleable(value = picked, enabled = !d.future, role = Role.Checkbox, onValueChange = { onClick() })
            .semantics { contentDescription = description }
            .testTag("day ${d.date}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            d.date.dayOfMonth.toString(),
            style = if (d.cents > 0) Type.small.copy(fontWeight = FontWeight.Bold) else Type.small,
            color = ink,
            maxLines = 1,
        )
        if (d.cents > 0) {
            Text(Money.whole(d.cents), style = Type.small.copy(fontSize = 10.5.sp, lineHeight = 13.sp), color = ink, maxLines = 1, softWrap = false)
        }
    }
}

/** An arrow printed on the paper rather than on the counter. */
@Composable
private fun PaperIcon(@DrawableRes icon: Int, description: String, onClick: () -> Unit, enabled: Boolean = true) {
    val c = LocalSlip.current
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(icon), description, tint = if (enabled) c.ink else c.inkFaded.copy(alpha = 0.35f))
    }
}
