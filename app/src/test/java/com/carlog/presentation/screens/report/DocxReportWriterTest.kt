package com.carlog.presentation.screens.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * DOCX собирается вручную, поэтому проверяется строго: пакет полный, каждая часть — корректный
 * XML (иначе Word откажется открывать файл), ссылки на картинки сходятся с самими картинками.
 */
class DocxReportWriterTest {

    private val fakePng = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())

    private fun writer(withCharts: Boolean = true) = DocxReportWriter(
        pageLabelTemplate = "Стр. ${DocxReportWriter.PAGE_MARK} из ${DocxReportWriter.PAGES_MARK}",
        language = "ru-RU",
        chartImage = { _, width -> if (withCharts) ChartImage(fakePng, width, 150f) else null },
        created = Instant.parse("2026-10-17T10:00:00Z")
    )

    private val document = ReportDocument(
        title = "Отчёт по автомобилю",
        subtitle = "Lada Vesta · за всё время",
        footer = "Car Log · Lada Vesta",
        blocks = listOf(
            ReportBlock.SectionTitle("Журнал ремонтов"),
            ReportBlock.Table(
                headers = listOf("Дата", "Что сделано", "Сумма"),
                weights = listOf(1f, 3f, 1f),
                rows = listOf(
                    listOf("01.05.2025", "Шаровая ×2\nРабота — 1 000 ₽", "3 000,00 ₽"),
                    listOf("02.06.2025", "Тормоза & колодки <передние>", "5 000,00 ₽")
                ),
                alignEnd = setOf(2),
                footer = listOf("Итого", "", "8 000,00 ₽")
            ),
            ReportBlock.Subtitle("Распределение"),
            ReportBlock.Pie(listOf(ChartPoint("ТО", 1.0, "1 ₽"))),
            ReportBlock.Bars(listOf(ChartPoint("янв 25", 1.0), ChartPoint("фев 25", 2.0))) { "$it" },
            ReportBlock.KeyValues(listOf("Всего" to "8 000,00 ₽")),
            ReportBlock.Note("Пояснение")
        )
    )

    private fun parts(bytes: ByteArray): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry -> result[entry.name] = zip.readBytes() }
        }
        return result
    }

    private fun xml(bytes: ByteArray): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun Document.all(localName: String): List<Element> {
        val nodes = getElementsByTagNameNS("*", localName)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun write(doc: ReportDocument = document, withCharts: Boolean = true): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        writer(withCharts).write(doc, out)
        return parts(out.toByteArray())
    }

    @Test
    fun `пакет содержит все обязательные части и каждая — корректный XML`() {
        val parts = write()
        listOf(
            "[Content_Types].xml", "_rels/.rels", "docProps/core.xml", "word/document.xml",
            "word/styles.xml", "word/footer1.xml", "word/_rels/document.xml.rels"
        ).forEach { name ->
            assertTrue("нет части $name", parts.containsKey(name))
            xml(parts.getValue(name)) // бросит исключение на некорректном XML
        }
    }

    @Test
    fun `спецсимволы экранируются, управляющие выбрасываются`() {
        val doc = document.copy(blocks = listOf(ReportBlock.Note("A & B <c> \"d\"\u0007 e")))
        val body = xml(write(doc).getValue("word/document.xml"))
        val texts = body.all("t").joinToString("|") { it.textContent }
        assertTrue(texts, texts.contains("A & B <c> \"d\" e"))
    }

    @Test
    fun `таблица — шапка повторяется на страницах, строки и итог на месте`() {
        val body = xml(write().getValue("word/document.xml"))
        val table = body.all("tbl").first { tbl ->
            tbl.getElementsByTagNameNS("*", "gridCol").length == 3
        }
        val rows = table.getElementsByTagNameNS("*", "tr")
        assertEquals("шапка + 2 строки + итог", 4, rows.length)
        val headerRow = rows.item(0) as Element
        assertEquals(1, headerRow.getElementsByTagNameNS("*", "tblHeader").length)
        // Перевод строки в ячейке — разрыв внутри абзаца, а не потерянный текст
        val firstRow = rows.item(1) as Element
        assertEquals(1, firstRow.getElementsByTagNameNS("*", "br").length)
        // Сумма прижата вправо
        val sumCell = (rows.item(1) as Element).getElementsByTagNameNS("*", "tc").item(2) as Element
        assertEquals("right", (sumCell.getElementsByTagNameNS("*", "jc").item(0) as Element).getAttributeNS(W, "val"))
    }

    @Test
    fun `каждой картинке — своя связь и файл`() {
        val parts = write()
        val images = parts.keys.filter { it.startsWith("word/media/") }
        assertEquals("круговая и столбцы", 2, images.size)

        val rels = xml(parts.getValue("word/_rels/document.xml.rels")).all("Relationship")
        val imageRels = rels.filter { it.getAttribute("Type").endsWith("/image") }
        assertEquals(images.map { it.removePrefix("word/") }.toSet(), imageRels.map { it.getAttribute("Target") }.toSet())

        val body = xml(parts.getValue("word/document.xml"))
        val embeds = body.all("blip").map { it.getAttributeNS(R_NS, "embed") }.toSet()
        assertEquals(imageRels.map { it.getAttribute("Id") }.toSet(), embeds)
        // id рисунков в документе уникальны — иначе Word «восстанавливает» файл
        val ids = body.all("docPr").map { it.getAttribute("id") }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `без картинок графиков в документе нет рисунков`() {
        val parts = write(withCharts = false)
        assertFalse(parts.keys.any { it.startsWith("word/media/") })
        assertEquals(0, xml(parts.getValue("word/document.xml")).all("drawing").size)
    }

    @Test
    fun `номер страницы — поля Word, текст подписи сохранён`() {
        val footer = xml(write().getValue("word/footer1.xml"))
        val fields = footer.all("instrText").map { it.textContent.trim() }
        assertEquals(listOf("PAGE", "NUMPAGES"), fields)
        val texts = footer.all("t").map { it.textContent }
        assertTrue(texts.toString(), texts.contains("Car Log · Lada Vesta"))
        assertTrue(texts.toString(), texts.contains("Стр. "))
        assertTrue(texts.toString(), texts.contains(" из "))
    }

    @Test
    fun `заголовки — встроенные стили Word, тело заканчивается sectPr`() {
        val body = xml(write().getValue("word/document.xml"))
        val styles = body.all("pStyle").map { it.getAttributeNS(W, "val") }
        assertTrue(styles.containsAll(listOf("Title", "Heading1", "Heading2", "Note")))
        val bodyElement = body.all("body").single()
        val last = generateSequence(bodyElement.lastChild) { it.previousSibling }.first { it is Element } as Element
        assertEquals("sectPr", last.localName)

        val styleNames = xml(write().getValue("word/styles.xml")).all("name").map { it.getAttributeNS(W, "val") }
        assertTrue(styleNames.containsAll(listOf("heading 1", "heading 2")))
    }

    @Test
    fun `имя файла DOCX`() {
        assertEquals(
            "CarLog_2026-10-17.docx",
            ReportFormRules.fileName(null, java.time.LocalDate.of(2026, 10, 17), ReportFormat.DOCX)
        )
    }

    private companion object {
        const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    }
}
