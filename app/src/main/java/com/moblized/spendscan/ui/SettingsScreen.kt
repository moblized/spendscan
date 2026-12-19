package com.moblized.spendscan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.moblized.spendscan.R
import com.moblized.spendscan.data.Bill
import com.moblized.spendscan.data.Extras
import com.moblized.spendscan.data.FuelCycle
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.data.FuelReset
import com.moblized.spendscan.data.PaperlessRun
import com.moblized.spendscan.data.ThemeChoice
import com.moblized.spendscan.data.UploadCounts
import com.moblized.spendscan.paperless.PaperlessConfig
import com.moblized.spendscan.paperless.SyncProblem
import com.moblized.spendscan.server.ModelKind
import com.moblized.spendscan.server.ServerConfig
import com.moblized.spendscan.server.ServerModels
import com.moblized.spendscan.ui.theme.LocalSlip
import com.moblized.spendscan.ui.theme.Type
import java.time.LocalDate

/** Where sending to Paperless-ngx stands, for the settings page. */
data class PaperlessView(
    val config: PaperlessConfig = PaperlessConfig(),
    val counts: UploadCounts? = null,
    val lastRun: PaperlessRun? = null,
    /** What the last connection check found. */
    val status: String? = null,
)

class PaperlessActions(
    val change: (PaperlessConfig) -> Unit = {},
    val connect: () -> Unit = {},
    val stop: () -> Unit = {},
    val sendNow: () -> Unit = {},
    val retry: () -> Unit = {},
)

@Composable
fun SettingsScreen(
    theme: ThemeChoice,
    onTheme: (ThemeChoice) -> Unit,
    receiptCount: Int,
    onExport: () -> Unit,
    version: String,
    updateStatus: String?,
    onCheckUpdates: () -> Unit,
    server: ServerConfig,
    onServer: (ServerConfig) -> Unit,
    serverModels: List<String>,
    serverStatus: String?,
    onFindModels: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    serverUrlRevision: Int = 0,
    paperless: PaperlessView = PaperlessView(),
    paperlessActions: PaperlessActions = PaperlessActions(),
    fuelCycle: FuelCycle = FuelCycle(),
    onFuelCycle: (FuelCycle) -> Unit = {},
    today: LocalDate = LocalDate.now(),
    extras: Extras = Extras(),
    onExtras: (Extras) -> Unit = {},
    bills: List<Bill> = emptyList(),
    /** Opens a bill to change, or a new one with null. */
    onBill: (Long?) -> Unit = {},
    onExportBusiness: () -> Unit = {},
) {
    val c = LocalSlip.current
    Column(modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            CounterIcon(R.drawable.ic_back, "Back", onBack)
            Text("Settings", style = Type.lead, color = c.onCounter)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        ) {
            Slip {
                Text("Appearance", style = Type.strong, color = c.ink)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Phone", theme == ThemeChoice.SYSTEM, { onTheme(ThemeChoice.SYSTEM) }, onPaper = true, modifier = Modifier.weight(1f))
                    Chip("Light", theme == ThemeChoice.LIGHT, { onTheme(ThemeChoice.LIGHT) }, onPaper = true, modifier = Modifier.weight(1f))
                    Chip("Dark", theme == ThemeChoice.DARK, { onTheme(ThemeChoice.DARK) }, onPaper = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(4.dp))
                Text("Phone follows your phone's dark mode setting. The app icon changes to match.", style = Type.small, color = c.inkFaded)

                SlipRule()

                ExtrasSection(extras, onExtras, bills, onBill, today)

                SlipRule()

                FuelSection(fuelCycle, onFuelCycle, today)

                SlipRule()

                ServerSection(server, onServer, serverModels, serverStatus, onFindModels, serverUrlRevision)

                SlipRule()

                PaperlessSection(paperless, paperlessActions)

                SlipRule()

                Text("Your receipts", style = Type.strong, color = c.ink)
                Spacer(Modifier.height(4.dp))
                val goesOnline = listOfNotNull(
                    "Photos of new scans also go to your language model server.".takeIf { server.isSet },
                    "Receipts with photos are copied to Paperless.".takeIf { paperless.config.isOn },
                )
                Text(
                    if (goesOnline.isEmpty()) {
                        "Receipts and photos are kept on this phone. The app only goes online to check for updates."
                    } else {
                        "Receipts and photos are kept on this phone. ${goesOnline.joinToString(" ")} The app only goes online for that and to check for updates."
                    },
                    style = Type.body,
                    color = c.inkFaded,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "If your phone backs up to Google, your receipt list goes with it. Photos don't.",
                    style = Type.small,
                    color = c.inkFaded,
                )
                Spacer(Modifier.height(10.dp))
                PaperButton(
                    if (receiptCount == 0) "Nothing to export yet" else "Export ${count(receiptCount, "receipt")} as CSV",
                    onExport,
                    Modifier.fillMaxWidth(),
                    enabled = receiptCount > 0,
                )
                Spacer(Modifier.height(4.dp))
                Text("Makes files of your receipts, items and fill-ups, for a spreadsheet.", style = Type.small, color = c.inkFaded)
                if (extras.business) {
                    Spacer(Modifier.height(10.dp))
                    PaperButton("Export business expenses", onExportBusiness, Modifier.fillMaxWidth(), enabled = receiptCount > 0)
                    Spacer(Modifier.height(4.dp))
                    Text("Just the receipts and fill-ups marked business, with gallons and odometer, for taxes.", style = Type.small, color = c.inkFaded)
                }

                SlipRule()

                Text("Updates", style = Type.strong, color = c.ink)
                Spacer(Modifier.height(4.dp))
                Text("SpendScan $version", style = Type.body, color = c.inkFaded)
                Spacer(Modifier.height(10.dp))
                PaperButton("Check for updates", onCheckUpdates, Modifier.fillMaxWidth())
                if (updateStatus != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(updateStatus, style = Type.small, color = c.ink)
                }
            }
        }
    }
}

/** Your own language model, for reading scans. Leave it empty and the phone reads them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerSection(
    server: ServerConfig,
    onServer: (ServerConfig) -> Unit,
    models: List<String>,
    status: String?,
    onFindModels: () -> Unit,
    urlRevision: Int,
) {
    val c = LocalSlip.current
    // What's typed stays here, so saving never gets in the way of the keyboard. It only resets when the app corrects the address.
    var url by rememberSaveable(urlRevision) { mutableStateOf(server.url) }
    var key by rememberSaveable { mutableStateOf(server.key) }

    Text("Language model server", style = Type.strong, color = c.ink)
    Spacer(Modifier.height(4.dp))
    Text(
        "Reads your scans with your own model. Leave the address empty and this phone reads them.",
        style = Type.body,
        color = c.inkFaded,
    )
    Spacer(Modifier.height(10.dp))
    PaperField(
        "Server address",
        url,
        {
            url = it
            onServer(server.copy(url = it))
        },
        keyboardType = KeyboardType.Uri,
        placeholder = "http://192.168.1.20:11434",
    )
    if (server.sendsInTheClear) {
        Spacer(Modifier.height(4.dp))
        Text(
            "This address isn't encrypted, so your photos could be read on the way there. Use https:// outside your home network.",
            style = Type.small,
            color = c.onHighlighter,
            modifier = Modifier.background(c.highlighter, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    PaperField(
        "API key, if it asks for one",
        key,
        {
            key = it
            onServer(server.copy(key = it))
        },
        keyboardType = KeyboardType.Password,
        visualTransformation = PasswordVisualTransformation(),
    )
    Spacer(Modifier.height(10.dp))
    PaperButton("Find models", onFindModels, Modifier.fillMaxWidth())
    if (status != null) {
        Spacer(Modifier.height(6.dp))
        Text(status, style = Type.small, color = c.ink)
    }
    // Grouped, so it's plain which models look at the photo and which can't fill in a receipt at all.
    val groups = models.groupBy(ServerModels::kind)
    ModelKind.entries.forEach { kind ->
        val names = groups[kind].orEmpty()
        if (names.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(modelGroupLabel(kind), style = Type.small, color = c.inkFaded)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                names.forEach { name ->
                    Chip(name, server.model == name, { onServer(server.copy(model = name)) }, onPaper = true)
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    PaperField("Model", server.model, { onServer(server.copy(model = it.trim())) }, placeholder = "qwen3.5:9b")
    // A name typed in by hand that the server didn't list won't work, and scans would quietly fall back to the phone.
    if (models.isNotEmpty() && server.model.isNotBlank() && models.none { ServerModels.same(it, server.model) }) {
        Spacer(Modifier.height(4.dp))
        Text(
            "This server didn't list that model. Pick one above, or download it on the server first.",
            style = Type.small,
            color = c.onHighlighter,
            modifier = Modifier.background(c.highlighter, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** The extras, each with a switch. Turning one off hides it; nothing saved with it is lost. */
@Composable
private fun ExtrasSection(extras: Extras, onExtras: (Extras) -> Unit, bills: List<Bill>, onBill: (Long?) -> Unit, today: LocalDate) {
    val c = LocalSlip.current
    Text("Extras", style = Type.strong, color = c.ink)
    Spacer(Modifier.height(2.dp))
    Text("Turn on the ones you want. Turning one off just hides it; nothing you saved with it is lost.", style = Type.small, color = c.inkFaded)
    Spacer(Modifier.height(6.dp))
    ExtraSwitch(
        "Business expenses",
        "Mark receipts and fill-ups as business, see the totals, and export them for taxes.",
        extras.business,
    ) { onExtras(extras.copy(business = it)) }
    ExtraSwitch(
        "Bills with no receipt",
        "Rent, phone or streaming bills that repeat are added on their day each month.",
        extras.bills,
    ) { onExtras(extras.copy(bills = it)) }
    if (extras.bills) {
        Column(Modifier.padding(start = 12.dp, bottom = 6.dp)) {
            bills.forEach { bill ->
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onBill(bill.id) }.padding(vertical = 5.dp)) {
                    LeaderRow(billLabel(bill), Money.format(bill.amountCents))
                    Text(billNext(bill, today), style = Type.small, color = c.inkFaded)
                }
            }
            Spacer(Modifier.height(4.dp))
            PaperButton("Add a bill", { onBill(null) }, Modifier.fillMaxWidth())
        }
    }
    ExtraSwitch(
        "Return reminders",
        "Set a return-by or warranty date on a receipt, and get a notification before it runs out.",
        extras.reminders,
    ) { onExtras(extras.copy(reminders = it)) }
    ExtraSwitch(
        "Split receipts",
        "Split one receipt, like a Walmart run, across categories, so budgets count each part.",
        extras.splits,
    ) { onExtras(extras.copy(splits = it)) }
}

@Composable
private fun ExtraSwitch(title: String, description: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalSlip.current
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.body, color = c.ink)
            Text(description, style = Type.small, color = c.inkFaded)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = on,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.ink,
                checkedTrackColor = c.highlighter,
                checkedBorderColor = c.ink,
                uncheckedThumbColor = c.inkFaded,
                uncheckedTrackColor = c.paperShade,
                uncheckedBorderColor = c.inkFaded,
            ),
        )
    }
}

fun modelGroupLabel(kind: ModelKind): String = when (kind) {
    ModelKind.PHOTOS -> "Read photos"
    ModelKind.TEXT -> "Text only. These work from what this phone reads."
    ModelKind.OCR -> "Only copy text off a page, so they can't fill in a receipt."
}

/** How often the Fuel page starts over, and from which day. */
@Composable
private fun FuelSection(cycle: FuelCycle, onChange: (FuelCycle) -> Unit, today: LocalDate) {
    val c = LocalSlip.current
    var picking by rememberSaveable { mutableStateOf(false) }

    Text("Fuel page", style = Type.strong, color = c.ink)
    Spacer(Modifier.height(4.dp))
    Text("Starts over every", style = Type.small, color = c.inkFaded)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FuelReset.entries.forEach { reset ->
            Chip(reset.label, cycle.reset == reset, { onChange(cycle.copy(reset = reset)) }, onPaper = true, modifier = Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(fuelCycleNote(cycle, today), style = Type.small, color = c.ink)
    Spacer(Modifier.height(4.dp))
    Text(
        "No fill-ups are deleted. The arrows at the top of the Fuel page go back to earlier ones.",
        style = Type.small,
        color = c.inkFaded,
    )
    if (cycle.reset != FuelReset.MONTH) {
        Spacer(Modifier.height(10.dp))
        PaperButton("Change the start day", { picking = true }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(4.dp))
        Text(
            "Pick any day one should start on, like a payday. The rest are counted from it.",
            style = Type.small,
            color = c.inkFaded,
        )
    }
    if (picking) {
        PickDate(
            cycle.periodOf(today).first,
            onPick = {
                onChange(cycle.copy(startEpochDay = it.toEpochDay()))
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

/** Copies of your receipts in your own Paperless-ngx. */
@Composable
private fun PaperlessSection(view: PaperlessView, actions: PaperlessActions) {
    val c = LocalSlip.current
    val config = view.config
    var url by rememberSaveable { mutableStateOf(config.url) }
    var token by rememberSaveable { mutableStateOf(config.token) }

    Text("Paperless-ngx", style = Type.strong, color = c.ink)
    Spacer(Modifier.height(4.dp))
    Text(
        "Sends a PDF of each receipt to your Paperless-ngx, with the store, date, total and category filled in. " +
            "Receipts you delete here stay in Paperless.",
        style = Type.body,
        color = c.inkFaded,
    )
    Spacer(Modifier.height(10.dp))
    PaperField(
        "Paperless address",
        url,
        {
            url = it
            actions.change(config.copy(url = it))
        },
        keyboardType = KeyboardType.Uri,
        placeholder = "https://paperless.example.com",
    )
    if (config.sendsInTheClear) {
        Spacer(Modifier.height(4.dp))
        Text(
            "This address isn't encrypted, so your receipts could be read on the way there. Use https:// outside your home network.",
            style = Type.small,
            color = c.onHighlighter,
            modifier = Modifier.background(c.highlighter, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    PaperField(
        "API token",
        token,
        {
            token = it
            actions.change(config.copy(token = it))
        },
        keyboardType = KeyboardType.Password,
        visualTransformation = PasswordVisualTransformation(),
    )
    Spacer(Modifier.height(4.dp))
    Text("In Paperless, open the menu under your name, choose My Profile, and copy the API Auth Token.", style = Type.small, color = c.inkFaded)
    Spacer(Modifier.height(10.dp))

    if (!config.isOn) {
        YellowButton("Connect and send receipts", actions.connect, Modifier.fillMaxWidth(), enabled = config.canConnect)
        view.status?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = Type.small, color = c.ink)
        }
        return
    }

    view.status?.let {
        Text(it, style = Type.small, color = c.ink)
        Spacer(Modifier.height(6.dp))
    }
    val counts = view.counts
    if (counts != null) {
        Text(paperlessSummary(counts), style = Type.body, color = c.ink)
        val problem = view.lastRun?.problem
        if (problem != null && (counts.waiting > 0 || problem == SyncProblem.REFUSED)) {
            Spacer(Modifier.height(4.dp))
            Text(
                paperlessProblem(problem),
                style = Type.small,
                color = c.onHighlighter,
                modifier = Modifier.background(c.highlighter, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (counts.refused > 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                "${count(counts.refused, "receipt")} couldn't go." + (counts.lastProblem?.let { " $it" } ?: ""),
                style = Type.small,
                color = c.stamp,
            )
        }
        if (counts.noPhotos > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                "${count(counts.noPhotos, "receipt")} typed in by hand ${if (counts.noPhotos == 1) "has" else "have"} no photo, so only this phone has them.",
                style = Type.small,
                color = c.inkFaded,
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PaperButton("Send now", actions.sendNow, Modifier.weight(1f))
        PaperButton("Stop sending", actions.stop, Modifier.weight(1f))
    }
    if (counts != null && counts.refused > 0) {
        Spacer(Modifier.height(8.dp))
        PaperButton("Try ${if (counts.refused == 1) "it" else "them"} again", actions.retry, Modifier.fillMaxWidth())
    }
}

fun paperlessSummary(counts: UploadCounts): String = when {
    counts.sent == 0 && counts.waiting == 0 -> "Nothing to send yet. Receipts with photos go as you save them."
    counts.waiting == 0 -> if (counts.sent == 1) "Your receipt with a photo is in Paperless." else "All ${counts.sent} receipts with photos are in Paperless."
    counts.sent == 0 -> "${count(counts.waiting, "receipt")} waiting to go."
    else -> "${count(counts.sent, "receipt")} in Paperless, ${counts.waiting} waiting to go."
}

fun paperlessProblem(problem: SyncProblem): String = when (problem) {
    SyncProblem.UNREACHABLE -> "Couldn't reach Paperless last time. SpendScan tries again whenever the phone is online."
    SyncProblem.REFUSED -> "Paperless turned down the token. Copy it again from My Profile in Paperless, then tap Send now."
    SyncProblem.NOT_PAPERLESS -> "Something answered at that address, but not Paperless. If a login page sits in front of Paperless, it has to let /api through."
    SyncProblem.SERVER_ERROR -> "Paperless had trouble on its end. SpendScan will try again in a while."
}
