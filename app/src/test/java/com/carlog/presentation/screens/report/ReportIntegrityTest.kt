package com.carlog.presentation.screens.report

import com.carlog.data.preferences.Currency
import com.carlog.presentation.screens.statistics.StatisticsCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Отчёт целиком, со всеми модулями и при каждом виде диапазона — то, что рисовальщики
 * обязаны принять. Сборщик и рисовальщики проверяются отдельно, а падают на стыке:
 * строка таблицы короче шапки — выход за границы и в PDF, и в DOCX.
 */
class ReportIntegrityTest {

    private val today = LocalDate.of(2026, 10, 17)
    private val strings = ReportStrings { id, args -> if (args.isEmpty()) "#$id" else "#$id(${args.joinToString("|")})" }

    private val ranges = listOf(
        ReportRange.AllTime,
        ReportRange.Dates(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)),
        ReportRange.Dates(LocalDate.of(2025, 6, 1), LocalDate.of(2025, 6, 20)),
        ReportRange.Mileage(80_000, 100_000)
    )

    private fun documentFor(range: ReportRange, includeAccidents: Boolean = true): ReportDocument {
        val source = ReportFixtures.sampleSource(today)
        val options = ReportOptions(
            sections = ReportSection.entries.toSet(),
            range = range,
            includeAccidentsInStatistics = includeAccidents
        )
        val statistics = StatisticsCalculator.calculate(source, range.toStatisticsQuery(today, includeAccidents))
        return ReportComposer(strings, Currency.RUB, today).compose(source, statistics, options)
    }

    @Test
    fun `каждая таблица согласована — строки, итог и ширины по числу колонок`() {
        ranges.forEach { range ->
            val tables = documentFor(range).blocks.filterIsInstance<ReportBlock.Table>()
            assertTrue("$range: в отчёте нет таблиц", tables.isNotEmpty())
            tables.forEach { table ->
                val columns = table.headers.size
                assertEquals("$range ${table.headers}: веса", columns, table.weights.size)
                table.rows.forEach { row -> assertEquals("$range ${table.headers}: строка $row", columns, row.size) }
                table.footer?.let { assertEquals("$range ${table.headers}: итог", columns, it.size) }
                assertTrue("$range: колонка справа вне таблицы", table.alignEnd.all { it in 0 until columns })
                assertTrue("$range: вес колонки не положительный", table.weights.all { it > 0f })
            }
        }
    }

    @Test
    fun `в каждом модуле есть содержимое под заголовком`() {
        ranges.forEach { range ->
            val blocks = documentFor(range).blocks
            blocks.forEachIndexed { index, block ->
                if (block is ReportBlock.SectionTitle) {
                    val next = blocks.getOrNull(index + 1)
                    assertTrue("$range: «${block.text}» без содержимого", next != null && next !is ReportBlock.SectionTitle)
                }
            }
        }
    }

    @Test
    fun `полный отчёт пишется в корректный DOCX при любом диапазоне`() {
        ranges.forEach { range ->
            val document = documentFor(range)
            val charts = document.blocks.count { it is ReportBlock.Pie || it is ReportBlock.Bars }
            val out = ByteArrayOutputStream()
            DocxReportWriter(
                pageLabelTemplate = "${DocxReportWriter.PAGE_MARK}/${DocxReportWriter.PAGES_MARK}",
                language = "ru-RU",
                chartImage = { _, width -> ChartImage(byteArrayOf(1, 2, 3), width, 100f) }
            ).write(document, out)

            val parts = linkedMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
                generateSequence { zip.nextEntry }.forEach { parts[it.name] = zip.readBytes() }
            }
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            parts.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, bytes) ->
                factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)) // бросит на битом XML
                assertTrue("$range $name пуст", bytes.isNotEmpty())
            }
            assertEquals("$range: картинок столько же, сколько графиков", charts, parts.keys.count { it.startsWith("word/media/") })
        }
    }

    @Test
    fun `отчёт без ДТП в статистике тоже согласован`() {
        val tables = documentFor(ReportRange.AllTime, includeAccidents = false).blocks.filterIsInstance<ReportBlock.Table>()
        tables.forEach { table -> table.rows.forEach { assertEquals(table.headers.size, it.size) } }
    }
}
