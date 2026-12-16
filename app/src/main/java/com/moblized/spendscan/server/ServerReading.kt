package com.moblized.spendscan.server

import com.moblized.spendscan.data.FuelType
import com.moblized.spendscan.data.FuelUnits
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.parse.Chains
import com.moblized.spendscan.parse.ParsedFuel
import com.moblized.spendscan.parse.ParsedItem
import com.moblized.spendscan.parse.ParsedReceipt
import com.moblized.spendscan.parse.ReceiptField
import com.moblized.spendscan.parse.ReceiptParser
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max

/** Where your language model runs. Works with anything that speaks the OpenAI API: Ollama, LM Studio, Open WebUI, llama.cpp, vLLM. */
data class ServerConfig(val url: String = "", val key: String = "", val model: String = "") {
    val isSet: Boolean get() = url.isNotBlank() && model.isNotBlank()

    /** The address as typed, with a scheme, and without a pasted endpoint on the end. */
    private val root: String
        get() {
            var u = url.trim().trimEnd('/')
            if (u.isEmpty()) return ""
            if (!u.contains("://")) u = "http://$u"
            for (suffix in listOf("/chat/completions", "/models")) u = u.removeSuffix(suffix)
            return u
        }

    /** True when the address names its own path, like ".../v1" or ".../api", rather than just a host. */
    val hasPath: Boolean get() = root.substringAfter("://").contains('/')

    /** The API's root. "192.168.1.20:11434" becomes "http://192.168.1.20:11434/v1"; an address with its own path stays as it is. */
    val apiBase: String
        get() = root.let { if (it.isEmpty() || hasPath) it else "$it/v1" }

    /** The same server at Open WebUI's API path. Open WebUI answers "/v1" with its web page instead. */
    fun withOpenWebUiPath(): ServerConfig = copy(url = "$root/api")

    /** Plain http to somewhere beyond the home network, where anyone along the way could read the photos. */
    val sendsInTheClear: Boolean
        get() {
            val base = apiBase
            if (!base.startsWith("http://")) return false
            val host = base.removePrefix("http://").substringBefore('/').substringBeforeLast(':').lowercase()
            return !isHomeNetworkHost(host)
        }
}

/** True for addresses that only lead somewhere on a home network (or a Tailscale one), where plain http stays private. */
fun isHomeNetworkHost(host: String): Boolean {
    if (host == "localhost" || !host.contains('.') || host.endsWith(".local") || host.endsWith(".lan") ||
        host.endsWith(".home.arpa") || host.endsWith(".ts.net")
    ) return true
    val parts = host.split('.').map { it.toIntOrNull() }
    if (parts.size != 4 || parts.any { it == null }) return false
    val a = parts[0]!!
    val b = parts[1]!!
    return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
}

/** What a model can do with a receipt, going by its name. In the order they're listed. */
enum class ModelKind {
    /** Looks at the photo itself. */
    PHOTOS,

    /** Works from the text this phone reads off the photo. */
    TEXT,

    /** Made only to copy the text off a page, like glm-ocr or deepseek-ocr. It can't answer with a receipt's details. */
    OCR,
}

object ServerModels {
    // Families that look at photos. Qwen 3.5 and later, Gemma 3 and later, Llama 4, Mistral Small 3.1 and later and
    // Ministral 3 do it in their standard versions, with no "vl" or "vision" in the name.
    private val VISION = Regex(
        """vl\b|vl[:-]|vision|llava|gemma[34]|pixtral|moondream|minicpm|paligemma|glm-?4(\.\d+)?v|smolvlm|internvl|""" +
            """qwen3\.[5-9]|qwen[23](\.5)?-?omni|llama-?4|mistral-small-?3\.[1-9]|ministral-?3""",
        RegexOption.IGNORE_CASE,
    )

    // "ocr" as its own part of the name: glm-ocr, deepseek-ocr, olmocr, paddleocr-vl. Not "democracy".
    private val OCR = Regex("""(?<![a-z])ocr|ocr(?![a-z])""", RegexOption.IGNORE_CASE)
    private val NOT_CHAT = Regex("""embed|rerank|whisper|tts""", RegexOption.IGNORE_CASE)

    fun kind(name: String): ModelKind = when {
        OCR.containsMatchIn(name) -> ModelKind.OCR
        VISION.containsMatchIn(name) -> ModelKind.PHOTOS
        else -> ModelKind.TEXT
    }

    fun looksLikeVision(name: String) = kind(name) == ModelKind.PHOTOS

    /** Leaves out models that can't chat, and lists the ones that see photos first and the ones that only copy text last. */
    fun tidy(names: List<String>): List<String> =
        names.filterNot { NOT_CHAT.containsMatchIn(it) }.distinct().sortedWith(compareBy({ kind(it).ordinal }, { it.lowercase() }))

    /** The same model, allowing for case and for Ollama's ":latest", which it adds when no tag is given. */
    fun same(a: String, b: String): Boolean {
        fun plain(n: String) = n.trim().lowercase().removeSuffix(":latest")
        return plain(a) == plain(b)
    }
}

data class ServerItem(val name: String, val quantity: Double, val amountCents: Long)

/** What the model said was on the receipt. */
data class ServerReceipt(
    val store: String?,
    val date: LocalDate?,
    val totalCents: Long?,
    val subtotalCents: Long?,
    val taxCents: Long?,
    val tipCents: Long?,
    val discountCents: Long?,
    val payment: String?,
    val category: String?,
    val items: List<ServerItem>,
    val gallonsMilli: Long? = null,
    val priceMilli: Long? = null,
    val fuelType: FuelType? = null,
) {
    val hasAnything: Boolean get() = !store.isNullOrBlank() || totalCents != null || items.isNotEmpty()
}

object ServerMerge {
    private fun close(a: Long?, b: Long?) = a != null && b != null && abs(a - b) <= 2

    /**
     * Prefers the model's reading and fills gaps from the phone's. A model can write a confident wrong number, so the
     * total is only left unmarked when something backs it up: it adds up, the phone read the same, or it's in the phone's text.
     */
    fun merge(server: ServerReceipt, phone: ParsedReceipt?, today: LocalDate): ParsedReceipt {
        val rawText = phone?.rawText.orEmpty()
        val name = server.store?.trim()?.takeIf { it.isNotEmpty() }
        val chain = name?.let { Chains.find(listOf(it)) }
        val store = chain?.name ?: name?.let(ReceiptParser::titleCase) ?: phone?.store

        val serverDate = server.date?.takeIf { !it.isBefore(today.minusYears(10)) && !it.isAfter(today.plusDays(1)) }
        val date = serverDate ?: phone?.date
        val datesDisagree = serverDate != null && phone?.date != null && serverDate != phone.date

        val items = server.items.filter { it.name.isNotBlank() && it.amountCents > 0 }
            .map { ParsedItem(it.name.trim(), it.quantity, it.amountCents) }
            .ifEmpty { phone?.items.orEmpty() }

        val total = server.totalCents ?: phone?.totalCents
        val subtotal = server.subtotalCents ?: phone?.subtotalCents
        val tax = server.taxCents ?: phone?.taxCents
        val tip = server.tipCents ?: phone?.tipCents
        val discount = server.discountCents ?: phone?.discountCents

        val base = subtotal ?: items.sumOf { it.amountCents }.takeIf { items.isNotEmpty() }
        val withExtras = base?.plus(tax ?: 0)?.plus(tip ?: 0)
        val addsUp = close(total, withExtras) || close(total, withExtras?.minus(discount ?: 0))
        val onPaper = total != null && rawText.replace(",", "").contains(Money.plain(total))

        val gallons = server.gallonsMilli?.takeIf { g ->
            g in 500..400_000 && (total == null || (total * 10_000 / g) in 1_500..12_000)
        }
        val fuel = if (gallons != null) {
            ParsedFuel(gallons, server.priceMilli?.takeIf { it in 1_000..12_000 } ?: phone?.fuel?.priceMilli, phone?.fuel?.type)
        } else {
            phone?.fuel
        }?.let { it.copy(type = server.fuelType ?: it.type) }

        // On fuel, gallons times price is its own check on the total.
        val fuelPrice = fuel?.priceMilli
        val fuelAddsUp = total != null && fuel != null && fuelPrice != null &&
            abs(FuelUnits.cost(fuel.gallonsMilli, fuelPrice) - total) <= max(5L, total / 250)
        val backedUp = addsUp || fuelAddsUp || onPaper || close(total, phone?.totalCents)

        return ParsedReceipt(
            store = store,
            date = date,
            totalCents = total,
            subtotalCents = subtotal,
            taxCents = tax,
            tipCents = tip,
            discountCents = discount,
            payment = server.payment?.trim()?.takeIf { it.isNotEmpty() } ?: phone?.payment,
            items = items,
            suggestedCategory = server.category?.trim()?.takeIf { it.isNotEmpty() } ?: chain?.category ?: phone?.suggestedCategory,
            unsure = buildSet {
                if (store == null) add(ReceiptField.STORE)
                if (date == null || datesDisagree) add(ReceiptField.DATE)
                if (!backedUp) add(ReceiptField.TOTAL)
            },
            rawText = rawText,
            fuel = fuel,
        )
    }
}

object ServerPrompt {
    const val SYSTEM = "You read store receipts and gas pump displays, and report exactly what they say as JSON."

    /** For a photo of a gas pump's display, when the station gave no receipt. */
    fun pump(phoneText: String?, categories: List<String>, today: LocalDate): String = buildString {
        appendLine("This is a photo of a gas pump's display after filling up. Read it and fill in the JSON.")
        appendLine()
        appendLine("""- total: the dollar amount of this sale, usually the largest number, to two decimals.""")
        appendLine("""- gallons: the amount pumped, usually to three decimals, like 12.345.""")
        appendLine("""- price_per_gallon: the price of the grade that was pumped, like 3.459. Pumps can show several grades. Pick the one where gallons times price equals the total.""")
        appendLine("""- store: the fuel brand, only if it's on the pump. Otherwise null.""")
        appendLine("""- fuel_type: regular, midgrade, premium, diesel or e85, only if the display shows which grade was pumped. Otherwise null.""")
        appendLine("""- category: the best fit from this list: ${categories.joinToString(", ")}.""")
        appendLine("""- date: only if shown, as YYYY-MM-DD. Today is $today.""")
        appendLine("""- subtotal, tax, tip, discount, payment: null. items: an empty list.""")
        appendLine("""- The digits may be on a segmented display. Read them carefully. Use null for anything you can't read. Don't guess.""")
        if (phoneText != null) {
            appendLine()
            appendLine("The phone also read this text from the photo. It often misreads these displays, so trust the photo:")
            append(phoneText.take(2000))
        }
    }

    fun user(hasPhoto: Boolean, phoneText: String?, categories: List<String>, today: LocalDate): String = buildString {
        appendLine("Read this receipt and fill in the JSON.")
        appendLine()
        appendLine("""- store: the business name, the way a person would say it.""")
        appendLine("""- date: the purchase date as YYYY-MM-DD. US receipts print the month first. Today is $today.""")
        appendLine("""- total: the final amount charged, including tax and any tip written in. Never use cash handed over, change, savings, rewards balances or printed tip suggestions.""")
        appendLine("""- subtotal, tax, tip, discount: only if printed. discount is a positive number.""")
        appendLine("""- payment: how it was paid, like "Visa 4242", "Debit" or "Cash".""")
        appendLine("""- category: the best fit from this list: ${categories.joinToString(", ")}.""")
        appendLine("""- items: everything bought, in order. name is as printed. quantity is how many, and 1 if not shown or if sold by weight. amount is the price of that whole line as a positive number. Leave out tax, totals, payments and discounts.""")
        appendLine("""- gallons, price_per_gallon: only for vehicle fuel pumped, like 12.345 and 3.459. Otherwise null.""")
        appendLine("""- fuel_type: for vehicle fuel, the grade printed: regular, midgrade, premium, diesel or e85. Otherwise null.""")
        appendLine("""- Money is a plain number like 12.99. Use null for anything not printed or that you can't read. Don't guess.""")
        if (phoneText != null) {
            appendLine()
            if (hasPhoto) appendLine("The phone also read this text from the receipt. It may have mistakes, so trust the photo when they differ:")
            else appendLine("You only have this text, which a phone read from the receipt. It may have mistakes:")
            append(phoneText.take(8000))
        }
    }
}
