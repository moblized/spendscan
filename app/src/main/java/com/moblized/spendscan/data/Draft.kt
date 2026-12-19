package com.moblized.spendscan.data

import com.moblized.spendscan.parse.ParsedReceipt
import com.moblized.spendscan.parse.ReceiptField
import java.time.LocalDate
import kotlin.math.abs

data class DraftItem(val key: Long, val name: String, val quantity: Double = 1.0, val amountText: String = "")

/** Part of the total going to another category. */
data class DraftSplit(val key: Long, val categoryId: Long, val amountText: String = "")

/** A receipt being reviewed or edited. Amounts stay as typed text until saved. */
data class Draft(
    val receiptId: Long? = null,
    val store: String = "",
    val date: LocalDate,
    val totalText: String = "",
    val subtotalText: String = "",
    val taxText: String = "",
    val tipText: String = "",
    val discountText: String = "",
    val categoryId: Long? = null,
    val payment: String = "",
    val note: String = "",
    val items: List<DraftItem> = emptyList(),
    val photos: List<String> = emptyList(),
    val rawText: String? = null,
    /** Fields to look at, marked with a highlighter until they're edited. */
    val unsure: Set<ReceiptField> = emptySet(),
    /** Nothing could be read from the photo. */
    val readFailed: Boolean = false,
    /** Who read it, when you have a server: your model, or this phone because the server couldn't. */
    val readNote: String? = null,
    val createdAt: Long = 0,
    val isFillUp: Boolean = false,
    val gallonsText: String = "",
    val priceText: String = "",
    val odometerText: String = "",
    val fullTank: Boolean = true,
    val fuelType: FuelType? = null,
    /** The odometer at the last fill-up, as a reminder of roughly what to expect. */
    val lastOdometer: Int? = null,
    /** What went in the tank last time, for a fill-up that doesn't say. */
    val lastFuelType: FuelType? = null,
    val business: Boolean = false,
    val returnBy: LocalDate? = null,
    val warrantyUntil: LocalDate? = null,
    val splits: List<DraftSplit> = emptyList(),
    /** The repeating bill that added it, kept through an edit. */
    val billId: Long? = null,
) {
    /** Marks it as a fill-up, with last time's fuel unless it already has one. */
    fun asFillUp(): Draft = copy(isFillUp = true, fuelType = fuelType ?: lastFuelType)

    val gallonsMilli: Long? get() = FuelUnits.parseMilli(gallonsText)?.takeIf { it > 0 }
    val priceMilli: Long? get() = FuelUnits.parseMilli(priceText)?.takeIf { it > 0 }

    /** What the gallons and price come to, for a fill-up with no total typed in. */
    val fuelCostCents: Long?
        get() {
            val gallons = gallonsMilli
            val price = priceMilli
            return if (isFillUp && gallons != null && price != null) FuelUnits.cost(gallons, price) else null
        }

    val totalCents: Long? get() = Money.parse(totalText) ?: fuelCostCents

    /** What the split parts come to. Parts with no amount yet count as nothing. */
    val splitCents: Long get() = splits.sumOf { cents(it.amountText)?.takeIf { c -> c > 0 } ?: 0 }

    /** What's left for the receipt's own category once the parts are taken off. */
    val restCents: Long? get() = totalCents?.minus(splitCents)

    /** The parts come to more than the whole receipt. */
    val splitTooBig: Boolean get() = splits.isNotEmpty() && (restCents ?: 0) < 0

    val canSave: Boolean get() = store.isNotBlank() && totalCents != null && categoryId != null && !splitTooBig

    private fun cents(s: String): Long? = Money.parse(s)

    val itemsCents: Long get() = items.sumOf { cents(it.amountText) ?: 0 }

    /**
     * How far the items are from what they should add up to; zero when they match or there's nothing to compare.
     * Positive means the items come to more than the receipt says.
     */
    val itemsOffByCents: Long
        get() {
            if (items.isEmpty()) return 0
            val expected = cents(subtotalText) ?: totalCents?.let {
                it - (cents(taxText) ?: 0) - (cents(tipText) ?: 0)
            } ?: return 0
            // Discounts are sometimes already taken off the prices and sometimes printed separately.
            val discount = cents(discountText) ?: 0
            val off = itemsCents - expected
            return when {
                abs(off) <= 2 -> 0
                abs(off - discount) <= 2 -> 0
                else -> off
            }
        }

    fun toReceipt(now: Long): Receipt = Receipt(
        id = receiptId ?: 0,
        store = store.trim(),
        dateEpochDay = date.toEpochDay(),
        totalCents = totalCents ?: 0,
        subtotalCents = cents(subtotalText),
        taxCents = cents(taxText),
        tipCents = cents(tipText),
        discountCents = cents(discountText),
        categoryId = categoryId ?: 0,
        payment = payment.trim().ifEmpty { null },
        note = note.trim().ifEmpty { null },
        photos = photos.joinToString("\n"),
        rawText = rawText,
        createdAt = if (createdAt != 0L) createdAt else now,
        business = business,
        returnByEpochDay = returnBy?.toEpochDay(),
        warrantyUntilEpochDay = warrantyUntil?.toEpochDay(),
        billId = billId,
    )

    /** The parts with an amount, in the order they were added. */
    fun toSplits(): List<ReceiptSplit> = splits.mapNotNull { s ->
        val amount = cents(s.amountText)?.takeIf { it > 0 } ?: return@mapNotNull null
        ReceiptSplit(receiptId = 0, categoryId = s.categoryId, amountCents = amount)
    }

    fun toFillUp(): FillUp? =
        if (!isFillUp) null
        else FillUp(
            receiptId = 0,
            gallonsMilli = gallonsMilli,
            priceMilli = priceMilli,
            odometer = FuelUnits.parseOdometer(odometerText),
            fullTank = fullTank,
            fuelType = fuelType?.name,
        )

    fun toItems(): List<ReceiptItem> = items.mapNotNull { i ->
        val amount = cents(i.amountText)
        if (i.name.isBlank() || amount == null) null
        else ReceiptItem(receiptId = 0, name = i.name.trim(), quantity = i.quantity, amountCents = amount)
    }

    companion object {
        private fun text(c: Long?) = c?.let { Money.plain(it) }.orEmpty()

        fun blank(today: LocalDate, categoryId: Long?) = Draft(date = today, categoryId = categoryId)

        /** Starts a review from what was read off the receipt. */
        fun fromParsed(
            parsed: ParsedReceipt?,
            photos: List<String>,
            today: LocalDate,
            categoryId: Long?,
            readNote: String? = null,
            lastOdometer: Int? = null,
            lastFuelType: FuelType? = null,
        ): Draft {
            if (parsed == null || (parsed.totalCents == null && parsed.store == null && parsed.items.isEmpty())) {
                return Draft(
                    date = today,
                    categoryId = categoryId,
                    photos = photos,
                    rawText = parsed?.rawText?.ifBlank { null },
                    unsure = ReceiptField.entries.toSet(),
                    readFailed = true,
                    readNote = readNote,
                    lastOdometer = lastOdometer,
                    lastFuelType = lastFuelType,
                )
            }
            return Draft(
                store = parsed.store.orEmpty(),
                date = parsed.date ?: today,
                totalText = text(parsed.totalCents),
                subtotalText = text(parsed.subtotalCents),
                taxText = text(parsed.taxCents),
                tipText = text(parsed.tipCents),
                discountText = text(parsed.discountCents),
                categoryId = categoryId,
                payment = parsed.payment.orEmpty(),
                items = parsed.items.mapIndexed { i, it -> DraftItem(i.toLong(), it.name, it.quantity, Money.plain(it.amountCents)) },
                photos = photos,
                rawText = parsed.rawText,
                unsure = parsed.unsure,
                readNote = readNote,
                isFillUp = parsed.fuel != null,
                gallonsText = parsed.fuel?.let { FuelUnits.plainMilli(it.gallonsMilli) }.orEmpty(),
                priceText = parsed.fuel?.priceMilli?.let(FuelUnits::plainMilli).orEmpty(),
                fuelType = parsed.fuel?.let { it.type ?: lastFuelType },
                lastOdometer = lastOdometer,
                lastFuelType = lastFuelType,
            )
        }

        fun fromSaved(
            r: Receipt,
            items: List<ReceiptItem>,
            fill: FillUp? = null,
            lastOdometer: Int? = null,
            lastFuelType: FuelType? = null,
            splits: List<ReceiptSplit> = emptyList(),
        ) = Draft(
            receiptId = r.id,
            store = r.store,
            date = r.date,
            totalText = Money.plain(r.totalCents),
            subtotalText = text(r.subtotalCents),
            taxText = text(r.taxCents),
            tipText = text(r.tipCents),
            discountText = text(r.discountCents),
            categoryId = r.categoryId,
            payment = r.payment.orEmpty(),
            note = r.note.orEmpty(),
            items = items.mapIndexed { i, it -> DraftItem(i.toLong(), it.name, it.quantity, Money.plain(it.amountCents)) },
            photos = r.photoList,
            rawText = r.rawText,
            createdAt = r.createdAt,
            isFillUp = fill != null,
            gallonsText = fill?.gallonsMilli?.let(FuelUnits::plainMilli).orEmpty(),
            priceText = fill?.priceMilli?.let(FuelUnits::plainMilli).orEmpty(),
            odometerText = fill?.odometer?.toString().orEmpty(),
            fullTank = fill?.fullTank ?: true,
            fuelType = fill?.type,
            lastOdometer = lastOdometer,
            lastFuelType = lastFuelType,
            business = r.business,
            returnBy = r.returnBy,
            warrantyUntil = r.warrantyUntil,
            splits = splits.mapIndexed { i, s -> DraftSplit(i.toLong(), s.categoryId, Money.plain(s.amountCents)) },
            billId = r.billId,
        )
    }
}
