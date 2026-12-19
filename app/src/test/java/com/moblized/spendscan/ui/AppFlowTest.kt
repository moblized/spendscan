package com.moblized.spendscan.ui

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.ComposeTimeoutException
import com.moblized.spendscan.data.Extras
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.moblized.spendscan.App
import com.moblized.spendscan.MainActivity
import com.moblized.spendscan.data.FillUp
import com.moblized.spendscan.data.FuelCycle
import com.moblized.spendscan.data.FuelPeriod
import com.moblized.spendscan.data.FuelReset
import com.moblized.spendscan.data.FuelSummary
import com.moblized.spendscan.data.FuelType
import com.moblized.spendscan.data.FuelUnits
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.data.Prefs
import com.moblized.spendscan.data.Receipt
import com.moblized.spendscan.paperless.FakePaperless
import com.moblized.spendscan.server.FakeHttpServer
import com.moblized.spendscan.server.ServerConfig
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.ServerSocket
import java.time.LocalDate
import java.time.YearMonth

/** Runs the real app, database and all, the way a person would use it. Only the camera and text reader are left out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h1800dp-xxhdpi")
class AppFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var app: App
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun start() {
        app = ApplicationProvider.getApplicationContext()
        // No update check during tests.
        app.prefs.updateCheckedAt = System.currentTimeMillis()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("Scan a receipt")
    }

    @After
    fun stop() {
        scenario.close()
        app.db.close()
    }

    private fun waitFor(text: String, substring: Boolean = false) {
        try {
            compose.waitUntil(timeoutMillis = 15_000) {
                compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            explain(text)
            throw e
        }
    }

    /** When something never appears, shows what was on screen instead. */
    private fun explain(text: String) {
        println("NEVER APPEARED: $text")
        runCatching { compose.onAllNodes(isRoot()).printToString(maxDepth = 12) }.onSuccess(::println).onFailure { println("no tree: $it") }
    }

    private fun waitGone(text: String) {
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun tap(text: String) {
        waitFor(text)
        compose.onAllNodesWithText(text)[0].performClick()
    }

    private fun tapIcon(description: String) = compose.onNodeWithContentDescription(description).performClick()

    private fun field(index: Int): SemanticsNodeInteraction = compose.onAllNodes(hasSetTextAction())[index]

    private fun addByHand(store: String, total: String, category: String? = null) {
        tap("Receipts")
        tapIcon("Add a receipt by hand")
        waitFor("Add a receipt")
        field(0).performTextInput(store)
        field(1).performTextInput(total)
        if (category != null) tap(category)
        compose.waitForIdle()
        tap("Save receipt")
    }

    private fun money(cents: Long) = Money.format(cents)

    @Test
    fun reopeningTheAppKeepsWorking() {
        addByHand("Kroger", "45.20")
        waitFor("Spent so far")
        // Back out of the app and open it again while the process is still alive.
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("Spent so far")
        waitFor("See all 1 receipt")
        // Turning the phone keeps everything too.
        scenario.recreate()
        waitFor("See all 1 receipt")
    }

    @Test
    fun startsOnAnEmptyMonth() {
        waitFor("No receipts in", substring = true)
        compose.onNodeWithText("Add one by hand").assertExists()
    }

    @Test
    fun aReceiptShowsUpInTheMonthAndCanBeDeleted() {
        addByHand("Kroger", "45.20", "Groceries")
        waitFor("Saved Kroger, ${money(4520)}.")

        // Saving lands on the month, with the receipt counted.
        waitFor("Spent so far")
        waitFor("See all 1 receipt")

        tap("See all 1 receipt")
        tap("Kroger")
        waitFor("Total")
        waitFor("Groceries")

        tapIcon("Delete receipt")
        tap("Delete")
        waitFor("Deleted Kroger, ${money(4520)}.")
        waitFor("No receipts yet")
    }

    @Test
    fun aSavedReceiptCanBeEdited() {
        addByHand("Kroger", "45.20")
        waitFor("Spent so far")
        tap("See all 1 receipt")
        tap("Kroger")
        waitFor("Total")
        tapIcon("Edit receipt")
        waitFor("Edit receipt")
        field(1).performTextClearance()
        field(1).performTextInput("50")
        tap("Save receipt")
        waitFor(money(5000))
        // Back on the receipt, not thrown to the month.
        waitFor("Total")
    }

    @Test
    fun savingNeedsAStoreAndATotal() {
        tap("Add one by hand")
        waitFor("Add the store and total to save.")
        field(0).performTextInput("Kroger")
        waitFor("Add the total to save.")
        field(1).performTextInput("abc")
        waitFor("Add the total to save.")
        field(1).performTextClearance()
        field(1).performTextInput("12")
        waitGone("Add the total to save.")
    }

    @Test
    fun theSameReceiptTwiceGetsAWarning() {
        addByHand("Kroger", "45.20")
        waitFor("Spent so far")
        addByHand("Kroger", "45.20")
        waitFor("Already saved?")
        tap("Discard this one")
        waitGone("Already saved?")
        waitFor("Receipts")
        assertEquals(1, runBlocking { app.db.dao().receiptsNow().size })
    }

    @Test
    fun goingBackFromAnUnsavedReceiptAsksFirst() {
        tap("Add one by hand")
        waitFor("Add a receipt")
        // Nothing typed yet: back just leaves.
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitGone("Add a receipt")

        tap("Add one by hand")
        waitFor("Add a receipt")
        field(0).performTextInput("Kroger")
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Discard this receipt?")
        tap("Keep editing")
        waitGone("Discard this receipt?")
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        tap("Discard")
        waitFor("No receipts in", substring = true)
    }

    @Test
    fun searchFindsItemsOnReceipts() {
        tap("Add one by hand")
        waitFor("Add a receipt")
        field(0).performTextInput("Kroger")
        field(1).performTextInput("3.49")
        tap("Add an item")
        waitFor("Items (1)")
        field(2).performTextInput("2% Milk")
        field(3).performTextInput("3.49")
        tap("Save receipt")
        waitFor("Spent so far")

        tap("Receipts")
        field(0).performTextInput("milk")
        waitFor("\"milk\" on your receipts")
        waitFor("Bought 1 time for ${money(349)}, about ${money(349)} each time")
        tapIcon("Clear search")
        waitGone("\"milk\" on your receipts")

        field(0).performTextInput("zucchini")
        waitFor("Nothing matches")
        tap("Clear filters")
        waitFor("Kroger")
    }

    @Test
    fun budgetsWarnWhenCrossed() {
        tap("Budgets")
        waitFor("Whole month")
        // The first field is the month; the next is the first category, Groceries.
        field(1).performTextInput("10")
        compose.waitForIdle()
        addByHand("Kroger", "45.20", "Groceries")
        waitFor("Saved Kroger, ${money(4520)}. Groceries is over budget by ${money(3520)}.")
        waitFor("OVER")
    }

    @Test
    fun categoriesCanBeAddedAndDeleted() {
        tap("Budgets")
        tap("Add a category")
        waitFor("Category name")
        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size.let { n -> field(n - 1).performTextInput("Coffee") }
        tap("Add")
        waitFor("Coffee")
        waitGone("Category name")

        tap("Coffee")
        waitFor("Category name")
        val nameField = compose.onNode(hasSetTextAction() and hasText("Coffee"))
        nameField.performTextClearance()
        // Emptied, it no longer matches by name, so find it by its hint.
        compose.onNode(hasSetTextAction() and hasText("Coffee, Kids, Vet")).performTextInput("Tea")
        tap("Save")
        waitFor("Tea")

        tap("Tea")
        waitFor("Category name")
        tap("Delete")
        waitGone("Tea")
    }

    @Test
    fun theCatchAllCategoryCantBeDeleted() {
        tap("Budgets")
        tap("Other")
        waitFor("Receipts from deleted categories land here, so this one stays.")
        compose.onAllNodesWithText("Delete").assertCountEquals(0)
        tap("Cancel")
        waitGone("Category name")
    }

    @Test
    fun theDateCanBePicked() {
        tap("Add one by hand")
        tap(LocalDate.now().full())
        tap("Set date")
        waitGone("Set date")
        waitFor("Add a receipt")
    }

    @Test
    fun aPhotoThatCantBeReadStillOpensForEditing() {
        scenario.close()
        val photo = File(app.cacheDir, "shared.jpg").apply { writeText("not really a picture") }
        val share = Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(photo))
        scenario = ActivityScenario.launch(share)
        compose.waitUntil(timeoutMillis = 90_000) {
            compose.onAllNodesWithText("No text could be read", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("Check this receipt")
        waitFor("Add the store and total to save.")
        // The photo was kept with the draft, and goes away if the draft does.
        assertEquals(1, File(app.filesDir, "receipts").list()?.size)
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Scan a receipt")
        compose.waitUntil(timeoutMillis = 5_000) { File(app.filesDir, "receipts").list().isNullOrEmpty() }
    }

    @Test
    fun theIconFollowsDarkMode() {
        val pm = app.packageManager
        fun state(name: String) = pm.getComponentEnabledSetting(ComponentName(app.packageName, "com.moblized.spendscan.$name"))

        tapIcon("Settings")
        tap("Dark")
        compose.waitUntil(timeoutMillis = 5_000) { state("LauncherDark") == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("LauncherLight"))

        tap("Light")
        compose.waitUntil(timeoutMillis = 5_000) { state("LauncherLight") == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state("LauncherDark"))
    }

    /** A stand-in for a language model server: answers like Ollama or LM Studio would. */
    private fun fakeServer(answer: String) = FakeHttpServer { request ->
        when (request.path) {
            "/v1/models" -> 200 to """{"data":[{"id":"nomic-embed-text"},{"id":"llama3.2:latest"},{"id":"qwen3-vl:8b"}]}"""
            "/v1/chat/completions" -> 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer)))).toString()
            else -> 404 to "{}"
        }
    }

    /** Shares a small real photo with the app, as if it had just been scanned. */
    private fun sharePhoto() {
        scenario.close()
        val photo = File(app.cacheDir, "receipt.jpg")
        photo.outputStream().use { Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        val share = Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(photo))
        scenario = ActivityScenario.launch(share)
    }

    private fun waitLong(text: String) = compose.waitUntil(timeoutMillis = 90_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aScanIsReadByYourServer() {
        val http = fakeServer(
            """{"store":"Kroger","date":"${LocalDate.now()}","total":6.93,"subtotal":6.48,"tax":0.45,"tip":null,"discount":null,
               "payment":"Visa 4242","category":"Groceries","items":[{"name":"2% Milk","quantity":1,"amount":3.49},{"name":"Bread","quantity":1,"amount":2.99}]}""",
        )
        try {
            app.prefs.setServer(ServerConfig(http.address, model = "qwen3-vl:8b"))
            sharePhoto()
            waitLong("Read by your server.")
            waitFor("Check this receipt")
            waitFor("Items (2)")
            tap("Save receipt")
            waitFor("Saved Kroger, ${money(693)}.")
            assertEquals("Groceries", runBlocking { app.dao.categoriesNow() }.first().name)
            val saved = runBlocking { app.dao.receiptsNow() }.single()
            assertEquals(runBlocking { app.dao.categoriesNow() }.first().id, saved.categoryId)
            assertEquals(45L, saved.taxCents)
            assertEquals("Visa 4242", saved.payment)
        } finally {
            http.close()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aModelTheServerDoesntHaveFallsBackToThePhoneAndSaysWhy() {
        val http = FakeHttpServer { request ->
            when (request.path) {
                "/v1/chat/completions" -> 404 to """{"error":{"message":"model \"qwen3-vl:8b-instruct\" not found, try pulling it first"}}"""
                else -> 404 to "{}"
            }
        }
        try {
            app.prefs.setServer(ServerConfig(http.address, model = "qwen3-vl:8b-instruct"))
            sharePhoto()
            waitLong("Your server doesn't have the model qwen3-vl:8b-instruct, so this phone read it. Pick one in Settings.")
            waitFor("Check this receipt")
        } finally {
            http.close()
        }
    }

    @Test
    fun aModelTheServerDoesntHaveIsPointedOutInSettings() {
        val http = fakeServer("{}")
        try {
            // Typed in by hand, from a guide, but this server only has the plain qwen3-vl:8b.
            app.prefs.setServer(ServerConfig(http.address, model = "qwen3-vl:8b-instruct"))
            tapIcon("Settings")
            tap("Find models")
            waitFor("Connected. This server doesn't have qwen3-vl:8b-instruct. Pick one of these instead.")
            waitFor("This server didn't list that model. Pick one above, or download it on the server first.")
            // The list says which models look at the photo.
            waitFor("Read photos")
            waitFor("Text only. These work from what this phone reads.")
            tap("qwen3-vl:8b")
            compose.waitUntil(timeoutMillis = 5_000) { app.prefs.server.value.model == "qwen3-vl:8b" }
            waitGone("This server didn't list that model. Pick one above, or download it on the server first.")
        } finally {
            http.close()
        }
    }

    @Test
    fun aPictureThatCantBeOpenedSaysSo() {
        scenario.close()
        val share = Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, Uri.fromFile(File(app.cacheDir, "not-there.jpg")))
        scenario = ActivityScenario.launch(share)
        waitFor("Couldn't open that picture. Try scanning the receipt instead.")
        compose.onAllNodesWithText("Check this receipt").assertCountEquals(0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aServerThatDoesntAnswerFallsBackToThePhone() {
        // Nothing listens on this port.
        val closed = ServerSocket(0).use { it.localPort }
        app.prefs.setServer(ServerConfig("http://127.0.0.1:$closed", model = "qwen3-vl:8b"))
        sharePhoto()
        waitLong("Your server didn't answer, so this phone read it.")
        waitFor("Check this receipt")
    }

    @Test
    fun yourServerIsSetUpInSettings() {
        val http = fakeServer("{}")
        try {
            tapIcon("Settings")
            waitFor("Language model server")
            tap("Find models")
            waitFor("Add the server's address first.")

            compose.onNode(hasSetTextAction() and hasText("http://192.168.1.20:11434")).performTextInput(http.address)
            tap("Find models")
            waitFor("Connected. Pick a model that can read images.")
            // Embedding models are left out, and one that can see photos is picked to start.
            compose.onAllNodesWithText("nomic-embed-text").assertCountEquals(0)
            assertEquals("qwen3-vl:8b", app.prefs.server.value.model)
            tap("llama3.2:latest")
            compose.waitUntil(timeoutMillis = 5_000) { app.prefs.server.value.model == "llama3.2:latest" }
            assertEquals(http.address, app.prefs.server.value.url)
            waitFor("Receipts and photos are kept on this phone. Photos of new scans also go to your language model server. The app only goes online for that and to check for updates.")
        } finally {
            http.close()
        }
    }

    @Test
    fun openWebUiGetsItsPathAddedInSettings() {
        val webui = FakeHttpServer { request ->
            when (request.path) {
                "/api/models" -> 200 to """{"data":[{"id":"qwen3-vl:8b"}]}"""
                else -> 200 to "<!doctype html><html><body>Open WebUI</body></html>"
            }
        }
        try {
            tapIcon("Settings")
            compose.onNode(hasSetTextAction() and hasText("http://192.168.1.20:11434")).performTextInput(webui.address)
            tap("Find models")
            waitFor("Connected. This server keeps its API at /api, so that's been added to the address. Pick a model that can read images.")
            assertEquals("${webui.address}/api", app.prefs.server.value.url)
            assertEquals("qwen3-vl:8b", app.prefs.server.value.model)
            // The field shows the corrected address, and typing still works after.
            compose.onNode(hasSetTextAction() and hasText("${webui.address}/api")).assertExists()
        } finally {
            webui.close()
        }
    }

    @Test
    fun openWebUiWithNoModelsSaysWhereToLook() {
        val webui = FakeHttpServer { request ->
            if (request.path == "/api/models") 200 to """{"data":[]}""" else 200 to "<!doctype html><html></html>"
        }
        try {
            tapIcon("Settings")
            compose.onNode(hasSetTextAction() and hasText("http://192.168.1.20:11434")).performTextInput(webui.address)
            tap("Find models")
            waitFor("Added /api to the address. Connected, but no models are available to this API key.", substring = true)
            assertEquals("${webui.address}/api", app.prefs.server.value.url)
        } finally {
            webui.close()
        }
    }

    @Test
    fun aBadServerAddressSaysWhatToCheck() {
        val closed = ServerSocket(0).use { it.localPort }
        tapIcon("Settings")
        compose.onNode(hasSetTextAction() and hasText("http://192.168.1.20:11434")).performTextInput("http://127.0.0.1:$closed")
        tap("Find models")
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodesWithText("Couldn't reach that address", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun paperlessIsSetUpInSettings() {
        val paperless = FakePaperless()
        try {
            addByHand("Kroger", "6.93")
            waitFor("Spent so far")
            tapIcon("Settings")
            waitFor("Paperless-ngx")
            compose.onNode(hasSetTextAction() and hasText("https://paperless.example.com")).performScrollTo().performTextInput(paperless.address)
            // Address, key and model for the language model server come first.
            val token = field(4)
            token.performScrollTo().performTextInput("wrong")
            compose.onNodeWithText("Connect and send receipts").performScrollTo().performClick()
            waitFor("Paperless turned down that token. Copy it again from My Profile in Paperless.")
            assertEquals(false, app.prefs.paperless.value.on)

            token.performTextClearance()
            token.performTextInput("secret")
            compose.onNodeWithText("Connect and send receipts").performScrollTo().performClick()
            waitFor("Connected. Sending your receipts now.")
            assertEquals(true, app.prefs.paperless.value.isOn)
            assertEquals(paperless.address, app.prefs.paperless.value.url)
            waitFor("1 receipt typed in by hand has no photo, so only this phone has them.")
            waitFor("Nothing to send yet. Receipts with photos go as you save them.")
            waitFor("Receipts with photos are copied to Paperless.", substring = true)

            compose.onNodeWithText("Stop sending").performScrollTo().performClick()
            waitFor("Stopped. Receipts already in Paperless stay there.")
            assertEquals(false, app.prefs.paperless.value.on)
        } finally {
            paperless.close()
        }
    }

    private fun key(label: String) = compose.onNodeWithTag("key $label").performClick()

    private fun keys(labels: String) = labels.filter { it != ' ' }.forEach { key(it.toString()) }

    @Test
    fun theCalculatorAddsUpAndKeepsATape() {
        tapIcon("Calculator")
        waitFor("Calculator")
        keys("12.5 + 3 =")
        waitFor("15.50")
        waitFor("12.5 + 3")

        // It's still there after leaving.
        tapIcon("Back")
        waitFor("Scan a receipt")
        tapIcon("Calculator")
        waitFor("12.5 + 3")

        keys("8 ÷ 0 =")
        waitFor("Can't divide by zero")
        key("C")
        waitGone("Can't divide by zero")

        tap("Clear tape")
        waitGone("12.5 + 3")
    }

    @Test
    fun theCalculatorFillsInATotal() {
        tap("Add one by hand")
        waitFor("Add a receipt")
        field(0).performTextInput("Kroger")
        tapIcon("Work out the total")
        waitFor("Work out the total")
        keys("20 + 5")
        tap("Use ${money(2500)}")
        waitFor("Add a receipt")
        compose.onNode(hasSetTextAction() and hasText("25.00")).assertExists()
        // What was typed in the receipt is still there.
        compose.onNode(hasSetTextAction() and hasText("Kroger")).assertExists()
        tap("Save receipt")
        waitFor("Saved Kroger, ${money(2500)}.")
    }

    @Test
    fun aFillUpIsTrackedUnderFuel() {
        tap("Fuel")
        waitFor("No fill-ups yet")
        tap("Add by hand")
        waitFor("Add a fill-up")
        field(0).performTextInput("Shell")
        // Gallons and price work out the total when it's left empty.
        field(2).performTextInput("10")
        field(3).performTextInput("3.50")
        field(4).performTextInput("50,000")
        tap("Diesel")
        tap("Save receipt")
        waitFor("Saved Shell, ${money(3500)}.")
        waitFor("Fuel so far")
        waitFor("10 gal of diesel at ${FuelUnits.pricePerGallon(3500)}, 50,000 mi")
        waitFor("Add your odometer at two full tanks in a row to see your miles per gallon.")

        // It counts as spending once, under Gas & auto.
        val saved = runBlocking { app.dao.receiptsNow() }.single()
        val gas = runBlocking { app.dao.categoriesNow() }.first { it.name == "Gas & auto" }
        assertEquals(gas.id, saved.categoryId)
        assertEquals(3500L, saved.totalCents)

        // The second full tank makes mileage possible: 300 miles on 10 gallons.
        tap("Add by hand")
        waitFor("Add a fill-up")
        waitFor("Last time 50,000")
        field(0).performTextInput("Exxon")
        field(1).performTextInput("30")
        field(2).performTextInput("10")
        field(4).performTextInput("50300")
        tap("Save receipt")
        waitFor("Saved Exxon, ${money(3000)}.")
        waitFor("30.0")
        // Diesel again without asking, since that's what went in last time.
        waitFor("10 gal of diesel at ${FuelUnits.pricePerGallon(3000)}, 30.0 mpg, 50,300 mi")
        assertEquals(listOf(FuelType.DIESEL, FuelType.DIESEL), runBlocking { app.dao.fillUpsNow() }.map { it.fill.type })

        // A fill-up opens as its receipt, and deleting that takes it off Fuel too.
        tap("Exxon")
        waitFor("Per gallon")
        waitFor("Odometer")
        tapIcon("Delete receipt")
        tap("Delete")
        waitFor("Deleted Exxon, ${money(3000)}.")
        waitGone("Exxon")
        assertEquals(1, runBlocking { app.dao.fillUpsNow() }.size)
    }

    /** The real flow past the camera app: a pump photo arriving back in the app. */
    @Test
    fun theFuelPageCanStartOverEveryWeekOrTwo() {
        val today = LocalDate.now()
        tap("Fuel")
        tap("Add by hand")
        waitFor("Add a fill-up")
        field(0).performTextInput("Shell")
        field(1).performTextInput("40")
        tap("Save receipt")
        waitFor("Saved Shell, ${money(4000)}.")
        // By the month until it's changed.
        waitFor("Fuel so far")
        waitFor("Last 12 months")
        waitFor("This page starts over every month.")

        tap("Change in Settings")
        waitFor("Fuel page")
        waitFor("Your fuel totals start again on the 1st of each month.")
        tap("Week")
        val weekly = app.prefs.fuelCycle.value
        assertEquals(FuelReset.WEEK, weekly.reset)
        // Weeks start on the day this phone's calendar starts them, so the first one is the week today is in.
        assertTrue(today.toEpochDay() - weekly.startEpochDay in 0..6)
        waitFor(fuelCycleNote(weekly, today))
        tapIcon("Back")

        val week = weekly.periodOf(today)
        waitFor("Fuel so far this week")
        waitFor(week.title(today.year))
        waitFor("Last 12 weeks")
        waitFor("This page starts over every week.")
        waitFor(money(4000), substring = true)
        // Nothing is thrown away: last week is one arrow back, and empty.
        tapIcon("Previous week")
        waitFor(week.previous().title(today.year))
        waitFor(noFillUps(FuelSummary.of(emptyList(), week.previous(), today)))
        tapIcon("Next week")
        waitFor("Fuel so far this week")

        // Two weeks, counted from the same day. Setting the start day it already has changes nothing.
        tap("Change in Settings")
        tap("2 weeks")
        waitFor(fuelCycleNote(weekly.copy(reset = FuelReset.TWO_WEEKS), today))
        tap("Change the start day")
        tap("Set date")
        waitGone("Set date")
        assertEquals(FuelCycle(FuelReset.TWO_WEEKS, weekly.startEpochDay), app.prefs.fuelCycle.value)
        tapIcon("Back")
        waitFor("Fuel so far in these 2 weeks")
        waitFor("Last 24 weeks, 2 to a bar")
        waitFor(weekly.copy(reset = FuelReset.TWO_WEEKS).periodOf(today).title(today.year))

        // The choice is kept for the next time the app starts.
        assertEquals(FuelCycle(FuelReset.TWO_WEEKS, weekly.startEpochDay), Prefs(app).fuelCycle.value)

        // A new start day moves the stretches. Yesterday's start puts the fill-up from today in the second day of one.
        scenario.onActivity {
            ViewModelProvider(it)[AppModel::class.java].setFuelCycle(FuelCycle(FuelReset.WEEK, today.minusDays(1).toEpochDay()))
        }
        waitFor("Fuel so far this week")
        waitFor(FuelCycle(FuelReset.WEEK, today.minusDays(1).toEpochDay()).periodOf(today).title(today.year))
    }

    private fun model(): AppModel {
        lateinit var m: AppModel
        scenario.onActivity { m = ViewModelProvider(it)[AppModel::class.java] }
        return m
    }

    /**
     * Waits for [days] days to be picked and the total on screen to read [cents]. If they never do, shows what was
     * picked, what the model worked out, and the screen.
     */
    private fun waitForPicked(model: AppModel, cents: Long, days: Int) {
        val total = money(cents)
        try {
            compose.waitUntil(timeoutMillis = 15_000) {
                model.pickedFuelDays.size == days &&
                    compose.onAllNodes(hasTestTag("pick total") and hasText(total)).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: ComposeTimeoutException) {
            val pick = model.fuelPick.value
            println("PICKED ${model.pickedFuelDays.sorted()}; WORKED OUT ${pick.spentCents} on ${pick.days.sorted()}")
            explain("$total on $days days")
            throw e
        }
    }

    /** Three fill-ups: today, and the first and last days of last week. Returns last week. */
    private fun fillUpsThisWeekAndLast(): FuelPeriod {
        val today = LocalDate.now()
        val gas = runBlocking { app.dao.categoriesNow() }.first { it.name == "Gas & auto" }.id
        fun fillUp(store: String, date: LocalDate, cents: Long) = runBlocking {
            app.dao.saveReceipt(
                Receipt(store = store, dateEpochDay = date.toEpochDay(), totalCents = cents, categoryId = gas),
                emptyList(),
                FillUp(receiptId = 0, gallonsMilli = 10_000),
            )
        }
        // The page goes by the month, but its weeks start on the day this phone's calendar starts them.
        val lastWeek = FuelCycle(FuelReset.WEEK, app.prefs.fuelCycle.value.startEpochDay).periodOf(today).previous()
        fillUp("Shell", today, 4000)
        fillUp("Exxon", lastWeek.first, 3000)
        fillUp("Pilot", lastWeek.last, 2500)
        return lastWeek
    }

    @Test
    fun earlierWeeksAndMonthsAndAnyDaysAddUp() {
        val today = LocalDate.now()
        val lastWeek = fillUpsThisWeekAndLast()

        tap("Fuel")
        waitFor("Week by week")
        waitFor("This week")
        tap("Months")
        waitFor("Month by month")
        waitFor("This month")
        tap("Weeks")
        waitFor("Week by week")

        // A week from the list opens with all its days picked.
        val model = model()
        tap("Last week")
        waitFor("Add up fuel")
        waitFor("Fuel on 7 days", substring = true)
        waitForPicked(model, 5500, 7)
        waitFor("On the days you picked")
        waitFor("Exxon")
        waitFor("Pilot")

        // The week's total takes the whole week away, and brings it back.
        compose.onNodeWithTag("week ${lastWeek.first}").performClick()
        waitFor("Pick days to add up")
        waitForPicked(model, 0, 0)
        waitGone("On the days you picked")
        compose.onNodeWithTag("week ${lastWeek.first}").performClick()
        waitForPicked(model, 5500, 7)

        // Any other day adds on, even in another month, and taps off again.
        if (YearMonth.from(lastWeek.last) != YearMonth.from(today)) tapIcon("Next month")
        compose.onNodeWithTag("day $today").performClick()
        waitForPicked(model, 9500, 8)
        waitFor("Fuel on 8 days", substring = true)
        waitFor("3 fill-ups, 30 gal", substring = true)
        compose.onNodeWithTag("day $today").performClick()
        waitForPicked(model, 5500, 7)

        // A fill-up opens as its receipt, and coming back keeps the days picked.
        tap("Exxon")
        waitFor("Per gallon")
        tapIcon("Back")
        waitFor("Add up fuel")
        waitForPicked(model, 5500, 7)

        tap("Clear")
        waitFor("Pick days to add up")
        waitForPicked(model, 0, 0)

        // The calendar at the top of the Fuel page opens it too.
        tapIcon("Back")
        waitFor("Week by week")
        tapIcon("Add up days")
        waitFor("Add up fuel")
        waitFor("Pick days to add up")

        // A month from the list picks every day of it so far.
        tapIcon("Back")
        tap("Months")
        tap("This month")
        waitFor("Add up fuel")
        val thisMonth = listOf(today to 4000L, lastWeek.first to 3000L, lastWeek.last to 2500L)
            .filter { YearMonth.from(it.first) == YearMonth.from(today) }
            .sumOf { it.second }
        waitForPicked(model, thisMonth, today.dayOfMonth)
    }

    @Test
    fun aWeekTapsOnAndOffAgainAndAgain() {
        val lastWeek = fillUpsThisWeekAndLast()
        tap("Fuel")
        val model = model()
        tap("Last week")
        waitForPicked(model, 5500, 7)
        val week = "week ${lastWeek.first}"
        // It starts picked, so the first tap takes it away, the next puts it back, and so on, with no waiting between.
        repeat(10) { i ->
            compose.onNodeWithTag(week).performClick()
            val picked = i % 2 == 1
            waitForPicked(model, if (picked) 5500 else 0, if (picked) 7 else 0)
            println("TAP ${i + 1}: ${model.pickedFuelDays.size} days, worked out ${model.fuelPick.value.spentCents}")
        }
    }

    private fun pumpPhotoTaken() {
        val photo = File(app.cacheDir, "pump.jpg")
        photo.outputStream().use { Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        scenario.onActivity { ViewModelProvider(it)[AppModel::class.java].onPumpPhoto(Uri.fromFile(photo)) }
    }

    @Test
    fun thePumpButtonOpensTheCameraApp() {
        tap("Fuel")
        tap("Photo of the pump")
        compose.waitForIdle()
        scenario.onActivity { activity ->
            val started = Shadows.shadowOf(activity).nextStartedActivityForResult
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, started.intent.action)
            val output = started.intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            assertEquals("${app.packageName}.files", output?.authority)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPumpPhotoIsReadByYourServerIntoAFillUp() {
        val http = fakeServer(
            """{"store":null,"date":null,"total":42.70,"subtotal":null,"tax":null,"tip":null,"discount":null,"payment":null,
               "category":"Gas & auto","gallons":12.345,"price_per_gallon":3.459,"items":[]}""",
        )
        try {
            app.prefs.setServer(ServerConfig(http.address, model = "qwen3-vl:8b"))
            pumpPhotoTaken()
            waitLong("Read by your server.")
            waitFor("Check this fill-up")
            compose.onNode(hasSetTextAction() and hasText("42.70")).assertExists()
            compose.onNode(hasSetTextAction() and hasText("12.345")).assertExists()
            compose.onNode(hasSetTextAction() and hasText("3.459")).assertExists()
            // Pumps don't name the station, so it asks.
            waitFor("Which station?")
            waitFor("check this")
            tap("Save receipt")
            waitFor("Add the store to save.")
            field(0).performTextInput("Shell")
            tap("Save receipt")
            waitFor("Saved Shell, ${money(4270)}.")
            // Lands on Fuel, dated today, under Gas & auto, with the photo kept.
            waitFor("Fuel so far")
            val saved = runBlocking { app.dao.fillUpsNow() }.single()
            assertEquals(12_345L, saved.fill.gallonsMilli)
            assertEquals(LocalDate.now(), saved.date)
            val receipt = runBlocking { app.dao.receiptsNow() }.single()
            assertEquals(1, receipt.photoList.size)
            assertEquals(runBlocking { app.dao.categoriesNow() }.first { it.name == "Gas & auto" }.id, receipt.categoryId)
        } finally {
            http.close()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPumpPhotoNothingCanReadStillBecomesAFillUp() {
        // No server, and no text reader in this test: the numbers are typed in from the photo.
        pumpPhotoTaken()
        waitLong("Check this fill-up")
        waitFor("No numbers could be read from this photo", substring = true)
        waitFor("Fill-up")
        field(0).performTextInput("Shell")
        field(2).performTextInput("10")
        field(3).performTextInput("4")
        tap("Save receipt")
        waitFor("Saved Shell, ${money(4000)}.")
    }

    @Test
    fun aGasReceiptCanBecomeAFillUpAndBack() {
        tap("Add one by hand")
        waitFor("Add a receipt")
        field(0).performTextInput("Shell")
        field(1).performTextInput("40")
        // Only offered for the gas category, so other receipts stay simple.
        compose.onAllNodesWithText("This was a fill-up").assertCountEquals(0)
        tap("Gas & auto")
        tap("This was a fill-up")
        waitFor("Fill-up")
        tap("Not a fill-up")
        waitFor("This was a fill-up")
        tap("This was a fill-up")
        field(2).performTextInput("10")
        tap("Partial fill")
        tap("Save receipt")
        waitFor("Saved Shell, ${money(4000)}.")
        val saved = runBlocking { app.dao.fillUpsNow() }.single()
        assertEquals(10_000L, saved.fill.gallonsMilli)
        assertEquals(false, saved.fill.fullTank)

        // Edit it back to an ordinary receipt.
        tap("Shell")
        waitFor("Per gallon")
        tapIcon("Edit receipt")
        tap("Not a fill-up")
        tap("Save receipt")
        waitFor("Saved Shell, ${money(4000)}.")
        compose.waitUntil(timeoutMillis = 5_000) {
            // Lets the save finish: tests only run the app's queued work when asked to.
            compose.waitForIdle()
            runBlocking { app.dao.fillUpsNow() }.isEmpty()
        }
        assertEquals(1, runBlocking { app.dao.receiptsNow() }.size)
    }

    @Test
    fun exportIsOffWithNothingToExport() {
        tapIcon("Settings")
        waitFor("Nothing to export yet")
    }

    // Extras: business expenses, bills with no receipt, return reminders and split receipts.

    private val dao get() = app.db.dao()

    private fun noneWithText(text: String) = assertTrue(compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty())

    @Test
    fun aReceiptCanBeSplitMarkedBusinessAndGivenAReturnDate() {
        val today = LocalDate.now()
        tap("Add one by hand")
        waitFor("Add a receipt")
        field(0).performTextInput("Walmart")
        field(1).performTextInput("84.20")
        tap("Groceries")
        compose.onNodeWithText("Business expense").performScrollTo().performClick()

        compose.onNodeWithText("Split across categories").performScrollTo().performClick()
        waitFor("Groceries gets the rest: ${money(8420)}")
        // The part starts on a category the receipt isn't in. Switch it to Home from the list.
        compose.onNode(SemanticsMatcher("opens the category list") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Change category" })
            .performScrollTo().performClick()
        compose.onNode(hasText("Home") and hasAnyAncestor(isPopup())).performClick()
        field(2).performTextInput("22")
        waitFor("Groceries gets the rest: ${money(6220)}")

        compose.onNodeWithText("14 days").performScrollTo().performClick()
        tap("Save receipt")
        waitFor("Saved Walmart, ${money(8420)}.")

        val home = runBlocking { dao.categoriesNow() }.first { it.name == "Home" }.id
        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { dao.allSplitsNow() }.isNotEmpty() }
        assertEquals(listOf(home to 2200L), runBlocking { dao.allSplitsNow() }.map { it.categoryId to it.amountCents })
        val saved = runBlocking { dao.receiptsNow() }.single()
        assertEquals(true, saved.business)
        assertEquals(today.plusDays(14), saved.returnBy)

        // The month shows the return coming up and the business total.
        waitFor("Coming up")
        waitFor("Business")
        waitFor(businessLine(8420, 8420, today.year, true))
        tap("Return Walmart")
        waitFor("Split across categories")
        waitFor(dateLine("Return by", today.plusDays(14), today))
        assertEquals(1, compose.onAllNodesWithText(money(6220)).fetchSemanticsNodes().size)
    }

    @Test
    fun aBillAddsItsReceiptOnItsDay() {
        val today = LocalDate.now()
        tapIcon("Settings")
        compose.onNodeWithText("Add a bill").performScrollTo().performClick()
        waitFor("Save bill")
        field(0).performTextInput("Rent")
        field(1).performTextInput("1200")
        // Today's day, so it's due straight away with no question about this month.
        field(2).performTextInput(today.dayOfMonth.toString())
        tap("Save bill")
        waitFor("Saved your Rent bill.")
        val label = "Rent, on the ${ordinal(today.dayOfMonth)}"
        waitFor(label)

        compose.waitUntil(timeoutMillis = 10_000) { runBlocking { dao.receiptsNow() }.isNotEmpty() }
        val added = runBlocking { dao.receiptsNow() }.single()
        assertEquals("Rent", added.store)
        assertEquals(120_000L, added.totalCents)
        assertEquals(today, added.date)
        assertEquals("Home", runBlocking { dao.categoriesNow() }.first { it.id == added.categoryId }.name)

        // Coming back to the app doesn't add it again.
        scenario.recreate()
        waitFor(label)
        compose.waitForIdle()
        assertEquals(1, runBlocking { dao.receiptsNow() }.size)

        // It can be changed, then deleted; the receipt it added stays.
        tap(label)
        waitFor("Change bill")
        tapIcon("Delete bill")
        tap("Delete")
        waitFor("Deleted your Rent bill. The receipts it added stay.")
        waitGone(label)
        assertEquals(1, runBlocking { dao.receiptsNow() }.size)
    }

    @Test
    fun extrasCanBeSwitchedOffInSettings() {
        tapIcon("Settings")
        waitFor("Extras")
        waitFor("Export business expenses")
        for (name in listOf("Business expenses", "Bills with no receipt", "Return reminders", "Split receipts")) {
            compose.onNodeWithText(name).performScrollTo().performClick()
        }
        compose.waitUntil(timeoutMillis = 5_000) { app.prefs.extras.value == Extras(business = false, bills = false, reminders = false, splits = false) }
        waitGone("Add a bill")
        waitGone("Export business expenses")

        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        tap("Add one by hand")
        waitFor("Add a receipt")
        compose.waitForIdle()
        noneWithText("Business expense")
        noneWithText("Split across categories")
        noneWithText("Return by")
    }
}
