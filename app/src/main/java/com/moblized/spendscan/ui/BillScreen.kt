package com.moblized.spendscan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.moblized.spendscan.R
import com.moblized.spendscan.data.Bill
import com.moblized.spendscan.data.Bills
import com.moblized.spendscan.data.Category
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.ui.theme.LocalSlip
import com.moblized.spendscan.ui.theme.Type
import java.time.LocalDate
import java.time.YearMonth

/** What's typed into the bill form, checked: a bill ready to save, or null while something's missing. */
fun billFrom(id: Long, name: String, amountText: String, dayText: String, categoryId: Long?, business: Boolean): Bill? {
    val amount = Money.parse(amountText)?.takeIf { it > 0 } ?: return null
    val day = dayText.trim().toIntOrNull()?.takeIf { it in 1..31 } ?: return null
    if (name.isBlank() || categoryId == null) return null
    return Bill(id = id, name = name.trim(), amountCents = amount, categoryId = categoryId, dayOfMonth = day, startEpochDay = 0, business = business)
}

/** A bill that repeats every month with no receipt, like rent. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillScreen(
    bill: Bill?,
    categories: List<Category>,
    showBusiness: Boolean,
    today: LocalDate,
    onSave: (Bill, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalSlip.current
    var name by rememberSaveable { mutableStateOf(bill?.name.orEmpty()) }
    var amountText by rememberSaveable { mutableStateOf(bill?.amountCents?.let(Money::plain).orEmpty()) }
    var dayText by rememberSaveable { mutableStateOf(bill?.dayOfMonth?.toString().orEmpty()) }
    var categoryId by rememberSaveable {
        mutableStateOf(bill?.categoryId ?: (categories.firstOrNull { it.name.equals("Home", ignoreCase = true) } ?: categories.firstOrNull())?.id)
    }
    var business by rememberSaveable { mutableStateOf(bill?.business ?: false) }
    var thisMonthToo by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val ready = billFrom(bill?.id ?: 0, name, amountText, dayText, categoryId, business)
    val day = dayText.trim().toIntOrNull()?.takeIf { it in 1..31 }
    // Only a new bill whose day has already gone by this month has a choice about this month.
    val askAboutThisMonth = bill == null && day != null && Bills.thisMonthsHasPassed(day, today)

    Column(modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            CounterIcon(R.drawable.ic_back, "Back", onBack)
            Text(if (bill == null) "Add a bill" else "Change bill", style = Type.lead, color = c.onCounter, modifier = Modifier.weight(1f))
            if (bill != null) CounterIcon(R.drawable.ic_delete, "Delete bill", { confirmDelete = true })
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp),
        ) {
            Slip {
                Text(
                    "For a bill that comes every month with no receipt. On its day it adds itself, so your month and budgets count it.",
                    style = Type.small,
                    color = c.inkFaded,
                )
                Spacer(Modifier.height(12.dp))
                PaperField("Name", name, { name = it }, placeholder = "Rent")
                Spacer(Modifier.height(10.dp))
                Row {
                    PaperField("Amount", amountText, { amountText = it }, Modifier.weight(1f), keyboardType = KeyboardType.Decimal, placeholder = "0.00")
                    Spacer(Modifier.width(10.dp))
                    PaperField("Day of the month", dayText, { dayText = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), keyboardType = KeyboardType.Number, placeholder = "1 to 31")
                }
                Spacer(Modifier.height(4.dp))
                Text(day?.let(::billDay) ?: "Which day of the month it's due.", style = Type.small, color = c.inkFaded)

                Spacer(Modifier.height(12.dp))
                Text("Category", style = Type.small, color = c.inkFaded)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { cat -> Chip(cat.name, categoryId == cat.id, { categoryId = cat.id }, onPaper = true) }
                }
                if (showBusiness || business) {
                    Spacer(Modifier.height(10.dp))
                    Chip("Business expense", business, { business = !business }, onPaper = true)
                }
                if (askAboutThisMonth) {
                    SlipRule()
                    val month = YearMonth.from(today).name()
                    Text("$month's has already gone by.", style = Type.small, color = c.inkFaded)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Add $month's too", thisMonthToo, { thisMonthToo = true }, onPaper = true)
                        Chip("Start next month", !thisMonthToo, { thisMonthToo = false }, onPaper = true)
                    }
                }
                if (bill != null) {
                    Spacer(Modifier.height(10.dp))
                    Text("Changes count from the next one. Receipts it already added stay as they were.", style = Type.small, color = c.inkFaded)
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(c.counterDeep).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (ready == null) {
                Text(
                    when {
                        name.isBlank() -> "Add a name to save."
                        Money.parse(amountText)?.takeIf { it > 0 } == null -> "Add the amount to save."
                        day == null -> "Add a day from 1 to 31 to save."
                        else -> "Pick a category to save."
                    },
                    style = Type.small,
                    color = c.onCounterMuted,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            YellowButton("Save bill", { ready?.let { onSave(it, askAboutThisMonth && thisMonthToo) } }, Modifier.fillMaxWidth(), enabled = ready != null)
        }
    }

    if (confirmDelete && bill != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this bill?") },
            text = { Text("${bill.name} stops being added. The receipts it already added stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(bill.id)
                }) { Text("Delete", color = c.stamp) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep it", color = c.ink) } },
        )
    }
}
