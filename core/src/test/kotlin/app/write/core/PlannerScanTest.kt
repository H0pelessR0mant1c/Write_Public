package app.write.core

import app.write.core.export.Pdf
import app.write.core.scan.PlannerScan
import app.write.core.scan.TextLine
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Made-up receipts, bills and lists, laid out the way the on-device reader returns them (one line per row). */
class PlannerScanTest {
    private val today = LocalDate.of(2026, 12, 15)

    private fun lines(vararg rows: String, unsure: Set<Int> = emptySet()) = rows.mapIndexed { i, t ->
        TextLine(0.05f, 0.02f + i * 0.03f, 0.95f, 0.045f + i * 0.03f, t, confidence = if (i in unsure) 0.4f else 0.95f)
    }

    @Test fun `a receipt's total, shop, date and category`() {
        val r = PlannerScan.receipt(lines(
            "TAX INVOICE", "Corner Grocer", "12 Harbour Street", "Date : 14/12/2026 05:12 PM",
            "Oat milk 1 2.40", "Sourdough 1 3.80", "Sub Total 6.20", "VAT 5% 0.31", "Total Amount 6.51", "Card 6.51", "Change 0.00",
        ), today)
        assertNotNull(r)
        assertEquals("Corner Grocer", r.shop)
        assertEquals(651, r.cents)
        assertEquals(LocalDate.of(2026, 12, 14), r.date)
        assertEquals("Groceries", r.category)
    }

    @Test fun `a ticket with only an amount and a dotted date`() {
        val r = PlannerScan.receipt(lines("City Bus Company", "25.11.2026", "07:21:45", "4.50 AED", "Ticket seq.: 1234", "Retain the ticket till the end of your trip"), today)
        assertNotNull(r)
        assertEquals(450, r.cents)
        assertEquals("AED ", r.currency)
        assertEquals(LocalDate.of(2026, 11, 25), r.date)
        assertEquals("Transport", r.category)
    }

    @Test fun `a bill's due date and amount`() {
        val b = PlannerScan.bill(lines("Riverside Energy", "Your electricity bill", "Account number 0000 1111", "Amount due £84.20", "Payment due 28 December 2026"), today)
        assertNotNull(b)
        assertEquals("Riverside Energy", b.payee)
        assertEquals(8420, b.cents)
        assertEquals(LocalDate.of(2026, 12, 28), b.due)
        assertNull(PlannerScan.bill(lines("Corner Grocer", "Total 6.51"), today))
    }

    @Test fun `a list becomes to-dos, with unsure lines marked`() {
        val l = PlannerScan.list(lines("Saturday", "- buy stamps", "- call the plumber about", "the leak", "☐ return library books", unsure = setOf(4)))
        assertNotNull(l)
        assertEquals(listOf("buy stamps", "call the plumber about the leak", "return library books"), l.items)
        assertEquals(setOf(2), l.unsure)
        assertNull(PlannerScan.list(lines("Dear Sam,", "Thanks for the book.")))
    }

    @Test fun `a PDF with a page per picture, and nothing about who made it`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val pdf = String(Pdf.ofJpegs(listOf(Pdf.Page(jpeg, 100, 200), Pdf.Page(jpeg, 100, 100))), Charsets.ISO_8859_1)
        assertTrue(pdf.startsWith("%PDF-1.4"))
        assertTrue(pdf.contains("/Count 2"))
        assertTrue(pdf.contains("/MediaBox [0 0 595.00 1190.00]"))
        assertTrue(pdf.trimEnd().endsWith("%%EOF"))
        listOf("/Producer", "/Author", "/CreationDate", "/Creator").forEach { assertTrue(it !in pdf) }
        // Every offset in the cross-reference table points at its object.
        val xrefAt = pdf.substringAfterLast("startxref\n").trim().lines().first().toInt()
        val offsets = pdf.substring(xrefAt).lines().drop(3).takeWhile { it.endsWith(" n ") }.map { it.take(10).toInt() }
        offsets.forEachIndexed { i, o -> assertTrue(pdf.startsWith("${i + 1} 0 obj", o), "object ${i + 1}") }
    }
}
