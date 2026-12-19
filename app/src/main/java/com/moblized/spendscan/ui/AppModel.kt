package com.moblized.spendscan.ui

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moblized.spendscan.App
import com.moblized.spendscan.calc.CalcKey
import com.moblized.spendscan.calc.CalcState
import com.moblized.spendscan.calc.Calculator
import com.moblized.spendscan.data.Bill
import com.moblized.spendscan.data.Bills
import com.moblized.spendscan.data.Category
import com.moblized.spendscan.data.Draft
import com.moblized.spendscan.data.Extras
import com.moblized.spendscan.data.FALLBACK_CATEGORY
import com.moblized.spendscan.data.FillUp
import com.moblized.spendscan.data.FuelCalendar
import com.moblized.spendscan.data.FuelCycle
import com.moblized.spendscan.data.FuelPeriod
import com.moblized.spendscan.data.FuelPick
import com.moblized.spendscan.data.FuelSummary
import com.moblized.spendscan.data.ItemHit
import com.moblized.spendscan.data.ItemStats
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.data.MonthSummary
import com.moblized.spendscan.data.Receipt
import com.moblized.spendscan.data.ReceiptFilter
import com.moblized.spendscan.data.ReceiptItem
import com.moblized.spendscan.data.ReceiptRow
import com.moblized.spendscan.data.ReceiptSplit
import com.moblized.spendscan.data.Reminder
import com.moblized.spendscan.data.Reminders
import com.moblized.spendscan.data.Splits
import com.moblized.spendscan.data.RecentFuel
import com.moblized.spendscan.data.days
import com.moblized.spendscan.data.PaperlessRun
import com.moblized.spendscan.data.ThemeChoice
import com.moblized.spendscan.data.Upload
import com.moblized.spendscan.data.UploadCounts
import com.moblized.spendscan.data.budgetNote
import com.moblized.spendscan.export.Csv
import com.moblized.spendscan.paperless.PaperlessCheck
import com.moblized.spendscan.paperless.PaperlessConfig
import com.moblized.spendscan.paperless.PaperlessWork
import com.moblized.spendscan.parse.Chains
import com.moblized.spendscan.parse.PumpReader
import com.moblized.spendscan.parse.ReceiptField
import com.moblized.spendscan.parse.ReceiptParser
import com.moblized.spendscan.remind.ReminderNotices
import com.moblized.spendscan.remind.ReminderWork
import com.moblized.spendscan.scan.PumpDigits
import com.moblized.spendscan.scan.ReceiptOcr
import com.moblized.spendscan.server.ModelKind
import com.moblized.spendscan.server.ModelList
import com.moblized.spendscan.server.ServerConfig
import com.moblized.spendscan.server.ServerMerge
import com.moblized.spendscan.server.ServerModels
import com.moblized.spendscan.server.ServerOutcome
import com.moblized.spendscan.server.ServerProblem
import com.moblized.spendscan.update.AppRelease
import com.moblized.spendscan.update.Updates
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

enum class Tab { MONTH, RECEIPTS, FUEL, BUDGETS }

/** What's happening to a scan: the phone reads it first, then your server if you have one. */
enum class ReadingStage { NONE, PHONE, SERVER }

sealed interface Route {
    data object Tabs : Route
    data object Review : Route
    data class Detail(val id: Long) : Route
    data object Settings : Route

    /** [forTotal] means the answer can go into the receipt being reviewed. */
    data class Calculator(val forTotal: Boolean) : Route

    /** Adding up the fuel on days you pick. */
    data object FuelDays : Route

    /** Adding a repeating bill, or changing one when [id] is set. */
    data class BillEditor(val id: Long?) : Route
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    private val dao = app.dao
    private val prefs = app.prefs
    val updater = app.updater

    // Navigation
    val stack = MutableStateFlow<List<Route>>(listOf(Route.Tabs))
    val tab = MutableStateFlow(Tab.MONTH)

    fun selectTab(t: Tab) {
        tab.value = t
    }

    fun open(route: Route) {
        stack.value = stack.value + route
    }

    private fun pop() {
        if (stack.value.size > 1) stack.value = stack.value.dropLast(1)
    }

    /** The back button or arrow. Returns false when there's nothing left to go back to. */
    fun back(): Boolean {
        if (stack.value.last() == Route.Review) {
            if (draft.value != draftStart) confirmDiscard.value = true else discardDraft()
            return true
        }
        if (stack.value.size > 1) {
            pop()
            return true
        }
        if (tab.value != Tab.MONTH) {
            tab.value = Tab.MONTH
            return true
        }
        return false
    }

    // Theme
    val theme: StateFlow<ThemeChoice> = prefs.theme
    fun setTheme(choice: ThemeChoice) = prefs.setTheme(choice)

    /** Today, kept up to date when the app comes back to the front, since it may have been left open since yesterday. */
    private val currentDay = MutableStateFlow(LocalDate.now())

    /** Called when the app comes back to the front, in case the day changed while it was away. */
    fun refreshToday() {
        currentDay.value = LocalDate.now()
        addDueBills()
    }

    // Month
    val month = MutableStateFlow(YearMonth.now())
    /** Set when the month slip should feed out again, as when a receipt was just added. */
    val printSlip = MutableStateFlow(true)

    val categories: StateFlow<List<Category>> = dao.categories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val overallBudget: StateFlow<Long?> = prefs.overallBudget

    private fun range(m: YearMonth) = m.atDay(1).toEpochDay() to m.atEndOfMonth().toEpochDay()

    val summary: StateFlow<MonthSummary?> = month.flatMapLatest { m ->
        val (from, to) = range(m)
        val (prevFrom, prevTo) = range(m.minusMonths(1))
        combine(
            dao.receiptsBetween(from, to),
            dao.receiptsBetween(prevFrom, prevTo),
            categories,
            prefs.overallBudget,
            dao.splitsBetween(from, to),
        ) { receipts, previous, cats, budget, splits ->
            MonthSummary.of(m, receipts, previous, cats, budget, LocalDate.now(), splits)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** This calendar month's spending per category, for the Budgets screen. It moves on when a new month starts. */
    val spentThisMonth: StateFlow<Map<Long, Long>> = currentDay.map { YearMonth.from(it) }.distinctUntilChanged().flatMapLatest { m ->
        val (from, to) = range(m)
        combine(dao.receiptsBetween(from, to), dao.splitsBetween(from, to)) { rs, splits -> Splits.byCategory(rs, splits) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** What was marked as business in the year of the month being looked at. */
    val businessThisYear: StateFlow<Long> = month.map { it.year }.distinctUntilChanged().flatMapLatest { year ->
        dao.businessSpent(LocalDate.of(year, 1, 1).toEpochDay(), LocalDate.of(year, 12, 31).toEpochDay())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Return and warranty dates coming up, for the Month page. */
    val comingUp: StateFlow<List<Reminder>> = currentDay.flatMapLatest { today ->
        dao.receiptsWithDatesAhead(today.toEpochDay()).map { Reminders.upcoming(it, today, Reminders.RETURN_SHOWN, Reminders.WARRANTY_SHOWN) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun shiftMonth(by: Long) {
        val next = month.value.plusMonths(by)
        if (!next.isAfter(YearMonth.now())) month.value = next
    }

    // Receipts list
    val filter = MutableStateFlow(ReceiptFilter())

    private val itemHits: Flow<List<ItemHit>> = filter.map { it.query.trim() }.distinctUntilChanged().flatMapLatest { q ->
        if (q.length < 2) flowOf(emptyList()) else dao.searchItems(q)
    }

    private val allRows: StateFlow<List<ReceiptRow>> = dao.receiptRows().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val receiptCount: StateFlow<Int> = allRows.map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val otherCategories: Flow<Map<Long, Set<Long>>> = dao.allSplits().map(Splits::otherCategories)

    val rows: StateFlow<List<ReceiptRow>> = combine(allRows, filter, itemHits, otherCategories) { all, f, hits, others ->
        val ids = hits.map { it.receiptId }.toSet()
        if (f.isEmpty) all else all.filter { f.matches(it, ids, others) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val itemStats: StateFlow<ItemStats?> = combine(filter, itemHits) { f, hits ->
        ItemStats.of(f.query, hits)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun showReceipts(f: ReceiptFilter) {
        filter.value = f
        tab.value = Tab.RECEIPTS
    }

    fun receipt(id: Long): Flow<Receipt?> = dao.receipt(id)
    fun splits(id: Long): Flow<List<ReceiptSplit>> = dao.splits(id)

    /** Opens a receipt from a notification, on top of whatever was showing. */
    fun openReceipt(id: Long) {
        if (stack.value.lastOrNull() != Route.Detail(id)) open(Route.Detail(id))
    }
    fun items(id: Long): Flow<List<ReceiptItem>> = dao.items(id)
    fun photoFile(name: String): File = app.photos.file(name)

    // Scanning
    val reading = MutableStateFlow(ReadingStage.NONE)
    val scannerUnavailable = MutableStateFlow(false)
    private var skipServer: CompletableDeferred<Unit>? = null

    /** Pages came back from the scanner, or a photo was picked or shared. */
    fun onPages(pages: List<Uri>) = read(pages, pump = false)

    /** A photo of the pump's display, for when the station gave no receipt. */
    fun onPumpPhoto(photo: Uri) = read(listOf(photo), pump = true)

    private fun read(pages: List<Uri>, pump: Boolean) {
        if (pages.isEmpty()) return
        reading.value = ReadingStage.PHONE
        viewModelScope.launch {
            val today = LocalDate.now()
            val photos = app.photos.import(pages)
            if (photos.isEmpty()) {
                this@AppModel.reading.value = ReadingStage.NONE
                message.value = "Couldn't open that picture. Try scanning the receipt instead."
                return@launch
            }
            val files = photos.map(app.photos::file)
            val lines = runCatching { ReceiptOcr.read(app, files) }.getOrNull()
            val rows = withContext(Dispatchers.Default) { lines?.let { runCatching { ReceiptParser.rows(it) }.getOrNull() }.orEmpty() }
            val text = if (pump || lines == null) null else withContext(Dispatchers.Default) { runCatching { ReceiptParser.parse(rows, today) }.getOrNull() }

            // A pump's digits are made of bars, which the text reader can't make out, so they have a reader of their
            // own. It's used for a pump photo, and for a scan with nothing else on it, which may well be a pump.
            val (phone, asPump) = if (pump || text == null || (text.totalCents == null && text.store == null && text.items.isEmpty())) {
                val digits = withContext(Dispatchers.Default) { runCatching { files.flatMap(PumpDigits::read) }.getOrDefault(emptyList()) }
                val display = if (lines == null && digits.isEmpty()) null else withContext(Dispatchers.Default) { PumpReader.parseDisplay(rows, digits) }
                when {
                    pump -> display to true
                    display != null && digits.size >= 2 && (display.fuel != null || display.totalCents != null) -> display to true
                    else -> text to false
                }
            } else {
                text to false
            }

            var reading = phone
            var note: String? = when {
                pump -> "Read from the pump photo. Check the numbers against it."
                asPump -> "This looks like a gas pump, so it's set up as a fill-up. Check the numbers against the photo."
                else -> null
            }
            val config = prefs.server.value
            if (config.isSet && photos.isNotEmpty()) {
                this@AppModel.reading.value = ReadingStage.SERVER
                val categories = dao.categoriesNow().map { it.name }
                val skip = CompletableDeferred<Unit>().also { skipServer = it }
                val call = async(Dispatchers.IO) {
                    runCatching { app.server.read(config, files, phone?.rawText, categories, today, asPump) }
                        .getOrDefault(ServerOutcome.Failed(ServerProblem.NO_USABLE_ANSWER))
                }
                val outcome = select<ServerOutcome?> {
                    call.onAwait { it }
                    skip.onAwait { null }
                }
                call.cancel()
                skipServer = null
                when (outcome) {
                    is ServerOutcome.Read -> {
                        reading = ServerMerge.merge(outcome.receipt, phone, today)
                        note = if (outcome.usedPhoto) "Read by your server." else "Read by your server from the phone's text, because this model can't see photos."
                    }
                    is ServerOutcome.Failed -> note = when (outcome.problem) {
                        ServerProblem.UNREACHABLE -> "Your server didn't answer, so this phone read it."
                        ServerProblem.REFUSED -> "Your server turned down the API key, so this phone read it."
                        ServerProblem.NO_SUCH_MODEL -> "Your server doesn't have the model ${config.model}, so this phone read it. Pick one in Settings."
                        ServerProblem.NO_USABLE_ANSWER -> "Your server's answer couldn't be used, so this phone read it."
                    }
                    null -> note = "Read by this phone."
                }
            }

            val suggested = if (asPump || reading?.fuel != null) Chains.AUTO else reading?.suggestedCategory
            val categoryId = pickCategory(reading?.store, suggested)
            val draft = Draft.fromParsed(reading, photos, today, categoryId, note, dao.lastOdometer(), dao.lastFuelType())
            // A pump is always a fill-up. A photo of one from the Fuel page was taken just now, so today's date is right.
            startDraft(
                when {
                    pump -> draft.asFillUp().copy(unsure = draft.unsure - ReceiptField.DATE)
                    asPump -> draft.asFillUp()
                    else -> draft
                },
            )
            this@AppModel.reading.value = ReadingStage.NONE
        }
    }

    /** Stops waiting for the server and uses what the phone read. */
    fun usePhoneReading() {
        skipServer?.complete(Unit)
    }

    // Your language model server
    val server: StateFlow<ServerConfig> = prefs.server
    val serverModels = MutableStateFlow<List<String>>(emptyList())
    val serverStatus = MutableStateFlow<String?>(null)

    /** Goes up when the app corrects the address itself, so the field on screen shows the change. */
    val serverUrlRevision = MutableStateFlow(0)

    fun setServer(config: ServerConfig) {
        prefs.setServer(config)
    }

    fun findModels() {
        val config = prefs.server.value
        if (config.url.isBlank()) {
            serverStatus.value = "Add the server's address first."
            return
        }
        serverStatus.value = "Checking..."
        serverModels.value = emptyList()
        viewModelScope.launch {
            val (used, result) = withContext(Dispatchers.IO) { app.server.findModels(config) }
            val pathAdded = used.url != config.url
            if (pathAdded) {
                prefs.setServer(prefs.server.value.copy(url = used.url))
                serverUrlRevision.value++
            }
            when (result) {
                is ModelList.Found -> {
                    val names = ServerModels.tidy(result.names)
                    serverModels.value = names
                    if (names.isEmpty()) {
                        val added = if (pathAdded) "Added /api to the address. " else ""
                        serverStatus.value = if (used.apiBase.endsWith("/api")) {
                            "${added}Connected, but no models are available to this API key. In Open WebUI, make the model Public under " +
                                "Admin Panel > Settings > Models, and check that Open WebUI's own model picker shows it."
                        } else {
                            "Connected, but the server didn't list any models. Check that a model is downloaded, or type its name below."
                        }
                    } else {
                        // Start on a model that can see photos, unless one's already chosen. The list has those first.
                        val current = prefs.server.value
                        if (current.model.isBlank()) prefs.setServer(current.copy(model = names.first()))
                        val chosen = prefs.server.value.model
                        val connected = if (pathAdded) "Connected. This server keeps its API at /api, so that's been added to the address." else "Connected."
                        serverStatus.value = when {
                            names.none { ServerModels.same(it, chosen) } -> "$connected This server doesn't have $chosen. Pick one of these instead."
                            ServerModels.kind(chosen) == ModelKind.OCR -> "$connected $chosen only copies text and can't fill in a receipt. Pick one that reads photos."
                            names.none { ServerModels.kind(it) == ModelKind.PHOTOS } -> "$connected None of these can read photos, so the model will work from the text this phone reads."
                            else -> "$connected Pick a model that can read images."
                        }
                    }
                }
                is ModelList.Failed -> serverStatus.value = when (result.problem) {
                    ServerProblem.UNREACHABLE -> "Couldn't reach that address. Check that the server is running and set to accept other devices, and that this phone can get to it."
                    ServerProblem.REFUSED -> if (pathAdded) "Found the server's API at /api and added it to the address, but it turned down that API key."
                    else "The server turned down that API key."
                    ServerProblem.NO_SUCH_MODEL,
                    ServerProblem.NO_USABLE_ANSWER -> "Something answered at that address, but it didn't list any models. Check the address and port, or type the model's name below."
                }
            }
        }
    }

    // Paperless-ngx
    val paperless: StateFlow<PaperlessConfig> = prefs.paperless
    val paperlessCounts: StateFlow<UploadCounts?> = dao.uploadCounts().stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val paperlessRun: StateFlow<PaperlessRun?> = prefs.paperlessRun
    val paperlessStatus = MutableStateFlow<String?>(null)

    fun upload(receiptId: Long): Flow<Upload?> = dao.upload(receiptId)

    fun setPaperless(config: PaperlessConfig) {
        prefs.setPaperless(config)
    }

    /** Checks the address and token, and starts sending if they work. */
    fun connectPaperless() {
        val config = prefs.paperless.value
        if (!config.canConnect) {
            paperlessStatus.value = "Add the address and the API token first."
            return
        }
        paperlessStatus.value = "Checking..."
        viewModelScope.launch {
            val check = withContext(Dispatchers.IO) { app.paperlessApi.check(config) }
            paperlessStatus.value = when (check) {
                is PaperlessCheck.Connected -> {
                    prefs.setPaperless(prefs.paperless.value.copy(on = true))
                    PaperlessWork.start(app, now = true)
                    "Connected. Sending your receipts now."
                }
                PaperlessCheck.Refused -> "Paperless turned down that token. Copy it again from My Profile in Paperless."
                PaperlessCheck.NotPaperless -> "Something answered at that address, but not Paperless. Check the address. " +
                    "If a login page sits in front of Paperless, it has to let /api through."
                PaperlessCheck.Unreachable -> "Couldn't reach that address. Check it, and that this phone can get to your server."
            }
        }
    }

    fun stopPaperless() {
        prefs.setPaperless(prefs.paperless.value.copy(on = false))
        paperlessStatus.value = "Stopped. Receipts already in Paperless stay there."
    }

    fun sendToPaperlessNow() {
        paperlessStatus.value = null
        PaperlessWork.start(app, now = true)
    }

    /** Clears what Paperless turned down so it all goes again. */
    fun retryPaperless() {
        viewModelScope.launch {
            dao.clearUploadProblems()
            PaperlessWork.start(app, now = true)
        }
    }

    private fun sendToPaperless() {
        if (prefs.paperless.value.isOn) PaperlessWork.start(app)
    }

    /** The category this store went under last time, or failing that, the one it usually belongs in. */
    private suspend fun pickCategory(store: String?, suggested: String?): Long? {
        val cats = dao.categoriesNow()
        val fallback = cats.firstOrNull { it.fixed }?.id ?: cats.firstOrNull { it.name == FALLBACK_CATEGORY }?.id
        if (!store.isNullOrBlank()) {
            dao.lastCategoryFor(store)?.let { last -> if (cats.any { it.id == last }) return last }
        }
        val name = suggested ?: store?.let(Chains::categoryOfStore)
        return cats.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id ?: fallback
    }

    // Reviewing and saving
    val draft = MutableStateFlow<Draft?>(null)
    private var draftStart: Draft? = null
    val confirmDiscard = MutableStateFlow(false)
    val duplicateWarning = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    private fun startDraft(d: Draft) {
        draft.value = d
        draftStart = d
        open(Route.Review)
    }

    fun addByHand() {
        viewModelScope.launch {
            val cats = dao.categoriesNow()
            startDraft(Draft.blank(LocalDate.now(), cats.firstOrNull { it.fixed }?.id ?: cats.firstOrNull()?.id))
        }
    }

    fun addFillUp() {
        viewModelScope.launch {
            val cats = dao.categoriesNow()
            val category = cats.firstOrNull { it.name.equals(Chains.AUTO, ignoreCase = true) }
                ?: cats.firstOrNull { it.name.contains("gas", ignoreCase = true) || it.name.contains("fuel", ignoreCase = true) }
                ?: cats.firstOrNull { it.fixed }
                ?: cats.firstOrNull()
            startDraft(Draft.blank(LocalDate.now(), category?.id).copy(lastOdometer = dao.lastOdometer(), lastFuelType = dao.lastFuelType()).asFillUp())
        }
    }

    fun edit(id: Long) {
        viewModelScope.launch {
            val r = dao.receiptNow(id) ?: return@launch
            startDraft(Draft.fromSaved(r, dao.itemsNow(id), dao.fillUpNow(id), dao.lastOdometer(), dao.lastFuelType(), dao.splitsNow(id)))
        }
    }

    fun fillUp(id: Long): Flow<FillUp?> = dao.fillUp(id)

    // Fuel
    val fuelCycle: StateFlow<FuelCycle> = prefs.fuelCycle

    /** A day in the stretch being looked at. Null is the one today is in, so the page moves on when a new one starts. */
    private val fuelDay = MutableStateFlow<LocalDate?>(null)

    val fuelSummary: StateFlow<FuelSummary?> = combine(dao.fillUps(), fuelDay, prefs.fuelCycle, currentDay) { rows, day, cycle, now ->
        withContext(Dispatchers.Default) { FuelSummary.of(rows, cycle.periodOf(day ?: now), now) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun showFuelPeriod(period: FuelPeriod) = showFuelDay(period.first)

    private fun showFuelDay(day: LocalDate) {
        val now = LocalDate.now()
        val period = prefs.fuelCycle.value.periodOf(day)
        if (period.first.isAfter(now)) return
        currentDay.value = now
        fuelDay.value = if (now in period) null else period.first
    }

    /** Changes how often the Fuel page starts over, and goes back to the stretch today is in. */
    fun setFuelCycle(cycle: FuelCycle) {
        prefs.setFuelCycle(cycle)
        fuelDay.value = null
    }

    private val fillUpRows = dao.fillUps().shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)

    /** Whether the Fuel page lists the last few months rather than weeks. */
    val fuelByMonth = MutableStateFlow(false)

    val fuelStretches: StateFlow<FuelStretches> = combine(fillUpRows, prefs.fuelCycle, currentDay, fuelByMonth) { rows, cycle, now, byMonth ->
        withContext(Dispatchers.Default) {
            FuelStretches(RecentFuel.weeks(rows, cycle, now), RecentFuel.months(rows, now), byMonth, RecentFuel.startDay(cycle))
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, FuelStretches())

    // Adding up days you pick. They stay picked until cleared, so opening a fill-up and coming back keeps them.
    private val fuelPicked = MutableStateFlow<Set<LocalDate>>(emptySet())
    private val fuelPickMonth = MutableStateFlow(YearMonth.now())

    /** The days picked right now, before what they add up to has been worked out. */
    internal val pickedFuelDays: Set<LocalDate> get() = fuelPicked.value

    val fuelCalendar: StateFlow<FuelCalendar?> = combine(fillUpRows, fuelPickMonth, prefs.fuelCycle, currentDay) { rows, m, cycle, now ->
        withContext(Dispatchers.Default) { FuelCalendar.of(rows, m, RecentFuel.startDay(cycle), now) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val fuelPick: StateFlow<FuelPick> = combine(fillUpRows, fuelPicked) { rows, days ->
        withContext(Dispatchers.Default) { FuelPick.of(rows, days) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, FuelPick.NONE)

    /** Opens the day picker. Given a week or a month, it starts with all of that picked instead. */
    fun addUpFuelDays(stretch: FuelPeriod? = null) {
        val today = LocalDate.now()
        currentDay.value = today
        if (stretch != null) {
            fuelPicked.value = FuelPick.toggle(emptySet(), stretch.days(), today)
            fuelPickMonth.value = YearMonth.from(minOf(stretch.last, today))
        } else {
            fuelPickMonth.value = YearMonth.from(fuelPicked.value.maxOrNull() ?: today)
        }
        open(Route.FuelDays)
    }

    /** Picks these days, or takes them away when they're all picked already. */
    fun toggleFuelDays(days: List<LocalDate>) {
        fuelPicked.value = FuelPick.toggle(fuelPicked.value, days, LocalDate.now())
    }

    fun clearFuelDays() {
        fuelPicked.value = emptySet()
    }

    fun shiftFuelPickMonth(by: Long) {
        val next = fuelPickMonth.value.plusMonths(by)
        if (!next.isAfter(YearMonth.now())) fuelPickMonth.value = next
    }

    // Calculator
    val calculator = MutableStateFlow(CalcState())

    fun pressKey(key: CalcKey) {
        calculator.value = Calculator.press(calculator.value, key)
    }

    fun clearTape() {
        calculator.value = Calculator.clearTape(calculator.value)
    }

    /** Puts the calculator's answer into the receipt's total and goes back to it. */
    fun useCalculatorAnswer() {
        val cents = calculator.value.cents ?: return
        draft.value?.let { draft.value = it.copy(totalText = Money.plain(cents), unsure = it.unsure - ReceiptField.TOTAL) }
        calculator.value = Calculator.press(calculator.value, CalcKey.Clear)
        pop()
    }

    fun updateDraft(d: Draft) {
        draft.value = d
    }

    /** Leaves the review, throwing away photos that were never saved to a receipt. */
    fun discardDraft() {
        val d = draft.value
        confirmDiscard.value = false
        duplicateWarning.value = false
        draft.value = null
        draftStart = null
        if (stack.value.last() == Route.Review) pop()
        if (d != null && d.receiptId == null && d.photos.isNotEmpty()) {
            viewModelScope.launch { app.photos.delete(d.photos) }
        }
    }

    fun saveDraft(allowDuplicate: Boolean = false) {
        val d = draft.value ?: return
        if (!d.canSave) return
        viewModelScope.launch {
            val receipt = d.toReceipt(System.currentTimeMillis())
            if (!allowDuplicate && dao.sameReceiptCount(receipt.store, receipt.dateEpochDay, receipt.totalCents, receipt.id) > 0) {
                duplicateWarning.value = true
                return@launch
            }
            duplicateWarning.value = false
            val receiptMonth = YearMonth.from(receipt.date)
            val (from, to) = range(receiptMonth)
            val before = dao.categorySpent(receipt.categoryId, from, to)
            dao.saveReceipt(receipt, d.toItems(), d.toFillUp(), d.toSplits())
            sendToPaperless()
            if (receipt.returnBy != null || receipt.warrantyUntil != null) remindersChanged()
            val after = dao.categorySpent(receipt.categoryId, from, to)
            val category = dao.categoriesNow().firstOrNull { it.id == receipt.categoryId }
            val note = category?.let { budgetNote(it.name, it.budgetCents, before, after) }

            draft.value = null
            draftStart = null
            pop()
            if (d.receiptId == null) {
                // Show where it landed.
                if (d.isFillUp) {
                    showFuelDay(receipt.date)
                    tab.value = Tab.FUEL
                } else {
                    month.value = receiptMonth
                    tab.value = Tab.MONTH
                    printSlip.value = true
                }
            }
            val saved = "Saved ${receipt.store}, ${Money.format(receipt.totalCents)}."
            message.value = if (note != null) "$saved $note" else saved
        }
    }

    fun deleteReceipt(id: Long) {
        viewModelScope.launch {
            val r = dao.receiptNow(id)
            dao.deleteReceipt(id)
            pop()
            if (r != null) {
                app.photos.delete(r.photoList)
                message.value = "Deleted ${r.store}, ${Money.format(r.totalCents)}."
            }
        }
    }

    // Budgets and categories
    fun setOverallBudget(cents: Long?) = prefs.setOverallBudget(cents)
    fun setBudget(c: Category, cents: Long?) = viewModelScope.launch { dao.updateCategory(c.copy(budgetCents = cents)) }
    fun renameCategory(c: Category, name: String) = viewModelScope.launch { dao.updateCategory(c.copy(name = name)) }

    fun addCategory(name: String) = viewModelScope.launch {
        val cats = dao.categoriesNow()
        dao.insertCategory(Category(name = name, position = (cats.filterNot { it.fixed }.maxOfOrNull { it.position } ?: -1) + 1))
    }

    fun deleteCategory(c: Category) = viewModelScope.launch {
        if (c.fixed) return@launch
        val fallback = dao.categoriesNow().firstOrNull { it.fixed } ?: return@launch
        dao.removeCategory(c, fallback.id)
    }

    // Export
    fun exportCsv() {
        viewModelScope.launch {
            val uris = withContext(Dispatchers.IO) {
                val receipts = dao.receiptsNow()
                val items = dao.allItemsNow()
                val cats = dao.categoriesNow()
                val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                val stamp = LocalDate.now()
                val a = File(dir, "spendscan-receipts-$stamp.csv").apply { writeText(Csv.receipts(receipts, cats, dao.allSplitsNow())) }
                val b = File(dir, "spendscan-items-$stamp.csv").apply { writeText(Csv.items(receipts, items, cats)) }
                val c = File(dir, "spendscan-fuel-$stamp.csv").apply { writeText(Csv.fuel(dao.fillUpsNow())) }
                listOf(a, b, c).map { FileProvider.getUriForFile(app, "${app.packageName}.files", it) }
            }
            share(uris, "Export receipts")
        }
    }

    /** Business expenses alone, for taxes. */
    fun exportBusiness() {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(app.cacheDir, "exports").apply { mkdirs() }
                val file = File(dir, "spendscan-business-${LocalDate.now()}.csv")
                file.writeText(Csv.business(dao.businessReceiptsNow(), dao.categoriesNow(), dao.fillUpsNow()))
                FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            }
            share(listOf(uri), "Export business expenses")
        }
    }

    private fun share(uris: List<Uri>, title: String) {
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = ClipData.newRawUri("SpendScan export", uris[0]).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        app.startActivity(
            Intent.createChooser(send, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }

    // Updates
    val update = MutableStateFlow<AppRelease?>(null)
    val updateProgress = MutableStateFlow<Float?>(null)
    val updateStatus = MutableStateFlow<String?>(null)
    /** The update already downloaded this session, and which version it is. */
    private var downloaded: Pair<Int, File>? = null

    init {
        checkForUpdateIfDue()
        // Picks up anything that didn't go last time.
        sendToPaperless()
    }

    private fun checkForUpdateIfDue() {
        val now = System.currentTimeMillis()
        if (now - prefs.updateCheckedAt < Updates.CHECK_EVERY_MS) return
        viewModelScope.launch {
            val latest = runCatching { updater.fetchLatest() }.getOrNull() ?: return@launch
            prefs.updateCheckedAt = now
            if (latest.versionCode <= updater.installedVersionCode || latest.apkUrl == null) return@launch
            val snoozed = prefs.snoozedVersion == latest.versionCode && now < prefs.snoozedUntil
            if (!snoozed) update.value = latest
        }
    }

    fun checkForUpdates() {
        updateStatus.value = "Checking..."
        viewModelScope.launch {
            val result = runCatching { updater.fetchLatest() }
            val latest = result.getOrNull()
            updateStatus.value = when {
                result.isFailure -> "Couldn't reach GitHub. Check your connection and try again."
                latest == null || latest.apkUrl == null || latest.versionCode <= updater.installedVersionCode -> "You have the latest version."
                else -> {
                    update.value = latest
                    null
                }
            }
        }
    }

    fun snoozeUpdate() {
        val r = update.value ?: return
        prefs.snoozedVersion = r.versionCode
        prefs.snoozedUntil = System.currentTimeMillis() + Updates.SNOOZE_MS
        update.value = null
    }

    fun installUpdate() {
        val r = update.value ?: return
        if (!updater.canInstall()) {
            updater.openInstallPermission()
            return
        }
        downloaded?.let { (version, file) ->
            if (version == r.versionCode && file.isFile) {
                updater.install(file)
                return
            }
        }
        updateProgress.value = 0f
        viewModelScope.launch {
            val result = runCatching { updater.download(r) { updateProgress.value = it } }
            updateProgress.value = null
            result.onSuccess {
                downloaded = r.versionCode to it
                updater.install(it)
            }.onFailure {
                message.value = "The download didn't finish. Check your connection and try again."
            }
        }
    }

    // Extras: business expenses, repeating bills, return and warranty reminders, and split receipts.
    val extras: StateFlow<Extras> = prefs.extras

    /** Set when Android should be asked whether this app may send notifications. */
    val askNotifications = MutableStateFlow(false)

    fun setExtras(e: Extras) {
        val was = prefs.extras.value
        prefs.setExtras(e)
        if (e.reminders && !was.reminders) remindersChanged()
        if (!e.reminders) ReminderWork.cancel(app)
        if (e.bills && !was.bills) addDueBills()
    }

    /** A return or warranty date was set, or reminders were turned on. */
    private fun remindersChanged() {
        if (!prefs.extras.value.reminders) return
        ReminderWork.schedule(app)
        ReminderWork.runNow(app)
        if (!ReminderNotices.allowed(app)) askNotifications.value = true
    }

    /** Once notifications are allowed, any reminder that was held back goes now rather than tomorrow morning. */
    fun notificationsAnswered(granted: Boolean) {
        askNotifications.value = false
        if (granted && prefs.extras.value.reminders) ReminderWork.runNow(app)
    }

    val bills: StateFlow<List<Bill>> = dao.bills().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val billLock = Mutex()

    /** Adds the receipts any bills have due, catching up on months the app wasn't opened. */
    fun addDueBills() {
        if (!prefs.extras.value.bills) return
        viewModelScope.launch {
            billLock.withLock {
                val today = LocalDate.now()
                val now = System.currentTimeMillis()
                for (bill in dao.billsNow()) {
                    val days = Bills.due(bill, today)
                    if (days.isNotEmpty()) dao.addBillReceipts(bill, days.map { Bills.receipt(bill, it, now) })
                }
            }
        }
    }

    suspend fun billNow(id: Long): Bill? = dao.billNow(id)

    /**
     * Saves a bill. A new one starts from today, or from the start of this month with [thisMonthToo]. Changing one
     * leaves the receipts it already added as they were.
     */
    fun saveBill(bill: Bill, thisMonthToo: Boolean) {
        viewModelScope.launch {
            billLock.withLock {
                if (bill.id == 0L) {
                    dao.insertBill(bill.copy(startEpochDay = Bills.start(LocalDate.now(), thisMonthToo).toEpochDay()))
                } else {
                    val old = dao.billNow(bill.id) ?: return@withLock
                    dao.updateBill(bill.copy(startEpochDay = old.startEpochDay, lastAddedEpochDay = old.lastAddedEpochDay))
                }
            }
            if (stack.value.last() is Route.BillEditor) pop()
            addDueBills()
            message.value = "Saved your ${bill.name} bill."
        }
    }

    fun deleteBill(id: Long) {
        viewModelScope.launch {
            val bill = dao.billNow(id)
            billLock.withLock { dao.deleteBill(id) }
            if (stack.value.last() is Route.BillEditor) pop()
            if (bill != null) message.value = "Deleted your ${bill.name} bill. The receipts it added stay."
        }
    }

    init {
        addDueBills()
        if (prefs.extras.value.reminders) ReminderWork.schedule(app)
    }
}
