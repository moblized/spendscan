package com.moblized.spendscan.export

import com.moblized.spendscan.data.Category
import com.moblized.spendscan.data.FillUpRow
import com.moblized.spendscan.data.FuelUnits
import com.moblized.spendscan.data.Money
import com.moblized.spendscan.data.Receipt
import com.moblized.spendscan.data.ReceiptItem
import com.moblized.spendscan.data.ReceiptSplit

/** Spreadsheet-ready copies of the receipts. */
object Csv {
    /** Quotes a cell. Text from a photo can start with "=", which spreadsheets would run as a formula. */
    fun cell(value: String?): String {
        val v = value.orEmpty().let { if (it.firstOrNull() in setOf('=', '+', '-', '@')) "'$it" else it }
        return if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
    }

    private fun money(c: Long?) = c?.let { Money.plain(it) }.orEmpty()

    /** "Home 12.00; Health 5.00": the parts of a receipt that went to other categories. */
    private fun splitText(splits: List<ReceiptSplit>, names: Map<Long, String>) =
        splits.joinToString("; ") { "${names[it.categoryId].orEmpty()} ${Money.plain(it.amountCents)}" }

    fun receipts(receipts: List<Receipt>, categories: List<Category>, splits: List<ReceiptSplit> = emptyList()): String {
        val names = categories.associate { it.id to it.name }
        val byReceipt = splits.groupBy { it.receiptId }
        val sb = StringBuilder("Date,Store,Category,Total,Subtotal,Tax,Tip,Discount,Paid with,Note,Business,Split,Return by,Warranty until\r\n")
        for (r in receipts) {
            sb.append(
                listOf(
                    r.date.toString(),
                    cell(r.store),
                    cell(names[r.categoryId]),
                    money(r.totalCents),
                    money(r.subtotalCents),
                    money(r.taxCents),
                    money(r.tipCents),
                    money(r.discountCents),
                    cell(r.payment),
                    cell(r.note),
                    if (r.business) "yes" else "",
                    cell(splitText(byReceipt[r.id].orEmpty(), names)),
                    r.returnBy?.toString().orEmpty(),
                    r.warrantyUntil?.toString().orEmpty(),
                ).joinToString(","),
            ).append("\r\n")
        }
        return sb.toString()
    }

    /** Business expenses alone, for taxes, with the fuel details a mileage log needs. */
    fun business(receipts: List<Receipt>, categories: List<Category>, fills: List<FillUpRow>): String {
        val names = categories.associate { it.id to it.name }
        val fillFor = fills.associateBy { it.fill.receiptId }
        val sb = StringBuilder("Date,Store,Category,Total,Subtotal,Tax,Tip,Paid with,Note,Gallons,Odometer\r\n")
        for (r in receipts.filter { it.business }.sortedWith(compareBy({ it.dateEpochDay }, { it.id }))) {
            val fill = fillFor[r.id]?.fill
            sb.append(
                listOf(
                    r.date.toString(),
                    cell(r.store),
                    cell(names[r.categoryId]),
                    money(r.totalCents),
                    money(r.subtotalCents),
                    money(r.taxCents),
                    money(r.tipCents),
                    cell(r.payment),
                    cell(r.note),
                    fill?.gallonsMilli?.let(FuelUnits::plainMilli).orEmpty(),
                    fill?.odometer?.toString().orEmpty(),
                ).joinToString(","),
            ).append("\r\n")
        }
        return sb.toString()
    }

    fun fuel(rows: List<FillUpRow>): String {
        val sb = StringBuilder("Date,Station,Fuel type,Gallons,Price per gallon,Total,Odometer,Full tank\r\n")
        for (r in rows) {
            sb.append(
                listOf(
                    r.date.toString(),
                    cell(r.store),
                    r.fill.type?.label.orEmpty(),
                    r.fill.gallonsMilli?.let(FuelUnits::plainMilli).orEmpty(),
                    r.fill.priceMilli?.let(FuelUnits::plainMilli).orEmpty(),
                    money(r.totalCents),
                    r.fill.odometer?.toString().orEmpty(),
                    if (r.fill.fullTank) "yes" else "no",
                ).joinToString(","),
            ).append("\r\n")
        }
        return sb.toString()
    }

    fun items(receipts: List<Receipt>, items: List<ReceiptItem>, categories: List<Category>): String {
        val names = categories.associate { it.id to it.name }
        val byId = receipts.associateBy { it.id }
        val sb = StringBuilder("Date,Store,Category,Item,Quantity,Amount\r\n")
        for (i in items) {
            val r = byId[i.receiptId] ?: continue
            val qty = if (i.quantity % 1.0 == 0.0) i.quantity.toLong().toString() else i.quantity.toString()
            sb.append(
                listOf(r.date.toString(), cell(r.store), cell(names[r.categoryId]), cell(i.name), qty, money(i.amountCents))
                    .joinToString(","),
            ).append("\r\n")
        }
        return sb.toString()
    }
}
