package com.carlog.presentation.screens.report

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream
import kotlin.math.max

/**
 * Рисует [ReportDocument] в PDF средствами Android (`PdfDocument`) — без сторонних библиотек.
 *
 * Документ проходится **дважды**: первый проход только раскладывает блоки и считает страницы,
 * второй рисует, уже зная их число, — иначе в подвале нельзя написать «Стр. 2 из 5».
 * Раскладка у проходов общая (один и тот же код с `canvas == null`), поэтому разойтись
 * они не могут.
 *
 * Графики рисует [ReportChartPainter] — тот же, что делает картинки для DOCX. Компоненты
 * экрана (Vico, Compose) вне окна не отрисовать, а снимок экрана дал бы растр вместо вектора.
 *
 * @param pageLabel подпись номера страницы: (номер, всего) → «Стр. 1 из 3».
 */
class PdfReportRenderer(private val pageLabel: (Int, Int) -> String) {

    /** @return число страниц */
    fun render(document: ReportDocument, out: OutputStream): Int {
        val pages = Pass(document, pdf = null, totalPages = 0).run()
        val pdf = PdfDocument()
        try {
            Pass(document, pdf, pages).run()
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
        return pages
    }

    /** На какой странице закончился каждый блок — раскладка без рисования, для тестов */
    internal fun blockPages(document: ReportDocument): List<Int> =
        Pass(document, pdf = null, totalPages = 0).also { it.run() }.blockPages

    private inner class Pass(
        private val document: ReportDocument,
        private val pdf: PdfDocument?,
        private val totalPages: Int
    ) {
        private var page: PdfDocument.Page? = null
        private var pageNumber = 0
        val blockPages = mutableListOf<Int>()
        private var y = 0f

        private val canvas: Canvas? get() = page?.canvas

        fun run(): Int {
            newPage()
            drawText(document.title, titlePaint, MARGIN, CONTENT_WIDTH)
            y += 4f
            drawText(document.subtitle, mutedPaint, MARGIN, CONTENT_WIDTH)
            y += 16f
            document.blocks.forEachIndexed { index, block ->
                when (block) {
                    is ReportBlock.SectionTitle -> sectionTitle(block.text, neededAfter(index))
                    is ReportBlock.Subtitle -> subtitle(block.text, neededAfter(index))
                    is ReportBlock.KeyValues -> keyValues(block.rows)
                    is ReportBlock.Table -> table(block)
                    is ReportBlock.Pie -> pie(block)
                    is ReportBlock.Bars -> bars(block)
                    is ReportBlock.Note -> note(block.text)
                }
                blockPages += pageNumber
            }
            finishPage()
            return pageNumber
        }

        // region страницы

        private fun newPage() {
            finishPage()
            pageNumber++
            page = pdf?.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            y = MARGIN
        }

        private fun finishPage() {
            val current = page ?: return
            val c = current.canvas
            val footerY = PAGE_HEIGHT - MARGIN / 2
            c.drawLine(MARGIN, footerY - 12f, PAGE_WIDTH - MARGIN, footerY - 12f, dividerPaint)
            c.drawText(document.footer, MARGIN, footerY, footerPaint)
            val label = pageLabel(pageNumber, totalPages)
            c.drawText(label, PAGE_WIDTH - MARGIN - footerPaint.measureText(label), footerY, footerPaint)
            pdf?.finishPage(current)
            page = null
        }

        /** Не помещается [height] — переходим на новую страницу */
        private fun ensureSpace(height: Float) {
            if (y + height > BOTTOM && y > MARGIN) newPage()
        }

        /**
         * Сколько места нужно под заголовком блока [index], чтобы рядом с ним осталось его
         * содержимое: график — целиком, у таблицы — шапка и первая строка. Раньше запас был один
         * на всё, и график уезжал на следующую страницу, а его заголовок оставался внизу прежней.
         */
        private fun neededAfter(index: Int): Float {
            val needed = when (val next = document.blocks.getOrNull(index + 1)) {
                null -> 0f
                is ReportBlock.SectionTitle -> measure(next.text, sectionPaint) + neededAfter(index + 1)
                is ReportBlock.Subtitle -> 4f + measure(next.text, subtitlePaint) + 4f + neededAfter(index + 1)
                is ReportBlock.KeyValues -> 0f
                is ReportBlock.Table -> tableStart(next)
                is ReportBlock.Pie -> charts.pie(null, next, MARGIN, 0f, CONTENT_WIDTH) + 8f
                is ReportBlock.Bars -> charts.barsHeight() + 10f
                is ReportBlock.Note -> measure(next.text, notePaint)
            }
            return max(needed, ORPHAN_GUARD)
        }

        // endregion

        // region блоки

        private fun sectionTitle(text: String, following: Float) {
            y += 10f
            // Заголовок без содержимого под ним внизу страницы — висячий
            ensureSpace(measure(text, sectionPaint) + 11f + following)
            drawText(text, sectionPaint, MARGIN, CONTENT_WIDTH)
            y += 3f
            canvas?.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, accentLinePaint)
            y += 8f
        }

        private fun subtitle(text: String, following: Float) {
            y += 4f
            ensureSpace(measure(text, subtitlePaint) + 4f + following)
            drawText(text, subtitlePaint, MARGIN, CONTENT_WIDTH)
            y += 4f
        }

        private fun note(text: String) {
            ensureSpace(measure(text, notePaint))
            drawText(text, notePaint, MARGIN, CONTENT_WIDTH)
            y += 6f
        }

        private fun keyValues(rows: List<Pair<String, String>>) {
            val labelWidth = CONTENT_WIDTH * 0.42f
            val valueWidth = CONTENT_WIDTH - labelWidth - 8f
            rows.forEach { (label, value) ->
                val labelLayout = ReportPaints.layout(label, mutedPaint, labelWidth)
                val valueLayout = ReportPaints.layout(value, bodyPaint, valueWidth)
                val height = max(labelLayout.height, valueLayout.height).toFloat() + ROW_GAP
                ensureSpace(height)
                ReportPaints.draw(canvas, labelLayout, MARGIN, y)
                ReportPaints.draw(canvas, valueLayout, MARGIN + labelWidth + 8f, y)
                y += height
            }
            y += 6f
        }

        private fun columnWidths(table: ReportBlock.Table): List<Float> {
            val totalWeight = table.weights.sum()
            return table.weights.map { CONTENT_WIDTH * it / totalWeight }
        }

        private fun rowLayouts(
            table: ReportBlock.Table,
            widths: List<Float>,
            cells: List<String>,
            paint: TextPaint
        ): List<StaticLayout> = cells.mapIndexed { i, text ->
            val alignment = if (i in table.alignEnd) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            ReportPaints.layout(text, paint, widths[i] - 2 * CELL_PADDING, alignment)
        }

        private fun heightOf(layouts: List<StaticLayout>): Float =
            (layouts.maxOfOrNull { it.height } ?: 0).toFloat() + 2 * CELL_PADDING

        /**
         * Сколько места нужно началу таблицы: шапка и первая строка порознь смысла не имеют.
         * Одно число для самой таблицы и для заголовка над ней — иначе они расходятся по страницам.
         */
        private fun tableStart(table: ReportBlock.Table): Float {
            val widths = columnWidths(table)
            val first = table.rows.firstOrNull()?.let { heightOf(rowLayouts(table, widths, it, tablePaint)) } ?: 0f
            val total = if (table.rows.size == 1) footerHeight(table, widths) else 0f
            return heightOf(rowLayouts(table, widths, table.headers, tableHeaderPaint)) + max(first + total, ORPHAN_GUARD)
        }

        private fun footerHeight(table: ReportBlock.Table, widths: List<Float>): Float =
            table.footer?.let { heightOf(rowLayouts(table, widths, it, tableHeaderPaint)) } ?: 0f

        private fun table(table: ReportBlock.Table) {
            val widths = columnWidths(table)

            // Раскладка ячеек строится один раз и для измерения, и для рисования: раньше
            // каждая ячейка раскладывалась дважды, а журнал заправок — это тысячи ячеек
            fun rowLayouts(cells: List<String>, paint: TextPaint) = rowLayouts(table, widths, cells, paint)

            fun drawRow(layouts: List<StaticLayout>, height: Float, background: Paint?) {
                background?.let { canvas?.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN, y + height, it) }
                var x = MARGIN
                layouts.forEachIndexed { i, cell ->
                    ReportPaints.draw(canvas, cell, x + CELL_PADDING, y + CELL_PADDING)
                    x += widths[i]
                }
                y += height
            }

            val header = rowLayouts(table.headers, tableHeaderPaint)
            val headerHeight = heightOf(header)

            ensureSpace(tableStart(table))
            drawRow(header, headerHeight, headerBackground)
            table.rows.forEachIndexed { index, row ->
                val cells = rowLayouts(row, tablePaint)
                val height = heightOf(cells)
                // Последняя строка — вместе с итогом: иначе «Итого» уезжало на новую страницу одно
                val below = if (index == table.rows.lastIndex) footerHeight(table, widths) else 0f
                if (y + height + below > BOTTOM) {
                    newPage()
                    drawRow(header, headerHeight, headerBackground)
                }
                drawRow(cells, height, if (index % 2 == 1) zebraBackground else null)
            }
            table.footer?.let { footer ->
                val cells = rowLayouts(footer, tableHeaderPaint)
                val height = heightOf(cells)
                ensureSpace(height)
                canvas?.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, dividerPaint)
                drawRow(cells, height, null)
            }
            y += 8f
        }

        private fun pie(pie: ReportBlock.Pie) {
            val height = charts.pie(null, pie, MARGIN, y, CONTENT_WIDTH)
            if (height <= 0f) return
            ensureSpace(height + 8f)
            charts.pie(canvas, pie, MARGIN, y, CONTENT_WIDTH)
            y += height + 10f
        }

        private fun bars(bars: ReportBlock.Bars) {
            ensureSpace(charts.barsHeight() + 10f)
            val height = charts.bars(canvas, bars, MARGIN, y, CONTENT_WIDTH)
            if (height > 0f) y += height + 6f
        }

        // endregion

        private fun drawText(text: String, paint: TextPaint, x: Float, width: Float) {
            val textLayout = ReportPaints.layout(text, paint, width)
            ReportPaints.draw(canvas, textLayout, x, y)
            y += textLayout.height
        }
    }

    private fun measure(text: String, paint: TextPaint): Float =
        ReportPaints.layout(text, paint, CONTENT_WIDTH).height.toFloat()

    // Свои кисти у каждого рисовальщика: генерации могут идти параллельно (см. ReportChartPainter)
    private val charts = ReportChartPainter()
    private val titlePaint = ReportPaints.textPaint(20f, bold = true)
    private val sectionPaint = ReportPaints.textPaint(14f, ReportPaints.ACCENT, bold = true)
    private val subtitlePaint = ReportPaints.textPaint(10.5f, bold = true)
    private val bodyPaint = ReportPaints.textPaint(9.5f)
    private val mutedPaint = ReportPaints.textPaint(9.5f, ReportPaints.MUTED)
    private val notePaint = ReportPaints.textPaint(8f, ReportPaints.MUTED, italic = true)
    private val tablePaint = ReportPaints.textPaint(8f)
    private val tableHeaderPaint = ReportPaints.textPaint(8f, bold = true)
    private val footerPaint = ReportPaints.textPaint(7.5f, ReportPaints.MUTED)

    private val dividerPaint = ReportPaints.line(ReportPaints.DIVIDER, 0.8f)
    private val accentLinePaint = ReportPaints.line(ReportPaints.ACCENT, 1.2f)
    private val headerBackground = ReportPaints.fill(ReportPaints.HEADER_BG)
    private val zebraBackground = ReportPaints.fill(ReportPaints.ZEBRA_BG)

    companion object {
        // A4 в пунктах PDF (1/72 дюйма)
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
        const val MARGIN = 36f
        const val CONTENT_WIDTH = PAGE_WIDTH - 2 * MARGIN
        // Низ области содержимого: ниже — подвал с номером страницы
        private const val BOTTOM = PAGE_HEIGHT - MARGIN - 18f
        private const val CELL_PADDING = 3f
        private const val ROW_GAP = 3f
        // Сколько места должно остаться под заголовком, чтобы он не повис внизу страницы
        private const val ORPHAN_GUARD = 48f
    }
}
