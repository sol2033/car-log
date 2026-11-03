package com.carlog.presentation.screens.report

import com.carlog.R
import com.carlog.data.preferences.Currency
import com.carlog.presentation.screens.statistics.StatisticsCalculator
import com.carlog.presentation.screens.statistics.StatisticsSource
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Образец отчёта в DOCX для проверки глазами: настоящие строки из `strings.xml`,
 * правдоподобные данные, все модули. Не проверка, а генератор — поэтому запускается
 * только по переменной окружения:
 *
 * ```
 * CARLOG_REPORT_SAMPLE=1 ./gradlew testDebugUnitTest --tests "*ReportSampleTest*"
 * ```
 *
 * Файл — `app/build/report-samples/sample.docx`. Графики здесь заглушки: настоящие
 * рисует Android (`ReportChartPainter`), на JVM его нет.
 */
class ReportSampleTest {

    @Test
    fun `образец DOCX со всеми модулями`() {
        assumeTrue(System.getenv("CARLOG_REPORT_SAMPLE") != null)

        val today = LocalDate.of(2026, 10, 17)
        val source = ReportFixtures.sampleSource(today)
        val options = ReportOptions(sections = ReportSection.entries.toSet())
        val statistics = StatisticsCalculator.calculate(source, options.range.toStatisticsQuery(today, false))
        val strings = ruStrings()
        val document = ReportComposer(strings, Currency.RUB, today).compose(source, statistics, options)

        val dir = File("build/report-samples").apply { mkdirs() }
        File(dir, "sample.docx").outputStream().use { out ->
            DocxReportWriter(
                pageLabelTemplate = strings.get(R.string.report_page_fields, DocxReportWriter.PAGE_MARK, DocxReportWriter.PAGES_MARK),
                language = "ru-RU",
                chartImage = { block, width -> placeholderChart(block, width) }
            ).write(document, out)
        }
    }

    /** Строки из values/strings.xml по id из R — как их отдал бы Context.getString */
    private fun ruStrings(): ReportStrings {
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml"))
        val nodes = xml.getElementsByTagName("string")
        val values = (0 until nodes.length).associate { i ->
            val node = nodes.item(i) as org.w3c.dom.Element
            node.getAttribute("name") to node.textContent.replace("\\'", "'").replace("\\\"", "\"")
        }
        return ReportStrings { id, args ->
            val template = values.getValue(names.getValue(id))
            if (args.isEmpty()) template else String.format(Locale("ru"), template, *args)
        }
    }

    /** Заглушка графика: столбцы цветом отчёта. PNG собирается вручную — java.awt в юнит-тестах Android нет */
    private fun placeholderChart(block: ReportBlock, widthPt: Float): ChartImage {
        val heightPt = if (block is ReportBlock.Pie) 130f else 144f
        val values = when (block) {
            is ReportBlock.Bars -> block.points.map { it.value }
            is ReportBlock.Pie -> block.slices.map { it.value }
            else -> emptyList()
        }
        val width = (widthPt * 2).toInt()
        val height = (heightPt * 2).toInt()
        val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val slot = width / values.size.coerceAtLeast(1)
        val pixels = Array(height) { y ->
            IntArray(width) { x ->
                val i = (x / slot.coerceAtLeast(1)).coerceAtMost(values.size - 1)
                val barTop = height - (values.getOrElse(i) { 0.0 } / max * (height - 20)).toInt()
                val inBar = values.isNotEmpty() && y >= barTop && x % slot in (slot / 6) until (slot * 5 / 6)
                if (inBar) 0x1565C0 else 0xFFFFFF
            }
        }
        return ChartImage(png(pixels, width, height), widthPt, heightPt)
    }

    private fun png(pixels: Array<IntArray>, width: Int, height: Int): ByteArray {
        val raw = ByteArrayOutputStream()
        pixels.forEach { row ->
            raw.write(0) // фильтр строки: без фильтра
            row.forEach { rgb -> raw.write(rgb shr 16 and 0xFF); raw.write(rgb shr 8 and 0xFF); raw.write(rgb and 0xFF) }
        }
        val buffer = ByteArrayOutputStream()
        val out = java.io.DataOutputStream(buffer)
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            out.writeInt(data.size)
            val body = type.toByteArray(Charsets.US_ASCII) + data
            out.write(body)
            out.writeInt(java.util.zip.CRC32().apply { update(body) }.value.toInt())
        }
        val header = java.io.ByteArrayOutputStream().also { h ->
            java.io.DataOutputStream(h).apply { writeInt(width); writeInt(height); write(byteArrayOf(8, 2, 0, 0, 0)) }
        }.toByteArray()
        chunk("IHDR", header)
        val deflated = ByteArrayOutputStream().also { d ->
            java.util.zip.DeflaterOutputStream(d).use { it.write(raw.toByteArray()) }
        }.toByteArray()
        chunk("IDAT", deflated)
        chunk("IEND", ByteArray(0))
        out.flush()
        return buffer.toByteArray()
    }
}
