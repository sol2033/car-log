package com.carlog.presentation.screens.report

import com.carlog.presentation.screens.statistics.charts.pieShareText
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.carlog.presentation.screens.statistics.charts.formatChartValue
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Шрифты, цвета и раскладка текста отчёта — общие для PDF и картинок графиков в DOCX.
 * Размеры — в пунктах (1/72 дюйма): на странице PDF это и есть единица холста.
 */
internal object ReportPaints {
    val TEXT = Color.rgb(0x21, 0x21, 0x21)
    val MUTED = Color.rgb(0x61, 0x61, 0x61)
    val ACCENT = Color.rgb(0x15, 0x65, 0xC0)
    val DIVIDER = Color.rgb(0xBD, 0xBD, 0xBD)
    val GRID = Color.rgb(0xE0, 0xE0, 0xE0)
    val HEADER_BG = Color.rgb(0xE3, 0xEB, 0xF6)
    val ZEBRA_BG = Color.rgb(0xF6, 0xF7, 0xF9)

    // Та же палитра, что у круговых диаграмм экрана статистики: категории узнаются по цвету
    val CHART_COLORS = intArrayOf(
        0xFF2196F3.toInt(), 0xFF4CAF50.toInt(), 0xFFFFC107.toInt(), 0xFFFF5722.toInt(),
        0xFF9C27B0.toInt(), 0xFF00BCD4.toInt(), 0xFFFF9800.toInt(), 0xFF795548.toInt(),
        0xFF607D8B.toInt(), 0xFFE91E63.toInt()
    )

    fun textPaint(size: Float, color: Int = TEXT, bold: Boolean = false, italic: Boolean = false) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(
                Typeface.DEFAULT,
                when {
                    bold -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
            )
        }

    fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    fun line(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = width
    }

    fun chartFill(index: Int) = fill(CHART_COLORS[index % CHART_COLORS.size])

    fun layout(
        text: String,
        paint: TextPaint,
        width: Float,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
    ): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(1))
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()

    fun draw(canvas: Canvas?, textLayout: StaticLayout, x: Float, top: Float) {
        val c = canvas ?: return
        c.save()
        c.translate(x, top)
        textLayout.draw(c)
        c.restore()
    }
}

/**
 * Круговая и столбцы отчёта. Рисуют на любом холсте: странице PDF или картинке для DOCX —
 * поэтому графики в обоих форматах одинаковые. `canvas == null` — только измерить высоту
 * (первый проход PDF раскладывает страницы, ничего не рисуя).
 *
 * Экземпляр — на одну генерацию, не синглтон: `TextPaint` не потокобезопасен, а отменённая
 * генерация дорисовывает файл в фоне, пока может идти уже следующая.
 */
internal class ReportChartPainter {

    private val legendPaint = ReportPaints.textPaint(9.5f)
    private val smallPaint = ReportPaints.textPaint(7f, ReportPaints.MUTED)
    private val gridPaint = ReportPaints.line(ReportPaints.GRID, 0.5f)
    private val axisPaint = ReportPaints.line(ReportPaints.DIVIDER, 0.8f)
    private val barPaint = ReportPaints.fill(ReportPaints.ACCENT)


    /** @return занятая высота */
    fun pie(canvas: Canvas?, pie: ReportBlock.Pie, left: Float, top: Float, width: Float): Float {
        val total = pie.slices.sumOf { it.value }
        if (total <= 0) return 0f
        val legendX = left + PIE_DIAMETER + 24f
        val legendWidth = left + width - legendX
        val legendRows = pie.slices.map { slice ->
            val share = pieShareText((slice.value / total).toFloat())
            ReportPaints.layout(
                "${slice.label} — ${slice.formatted} ($share)",
                legendPaint,
                legendWidth - 16f
            )
        }
        val legendHeight = legendRows.sumOf { it.height + 4 }.toFloat()

        canvas?.let { c ->
            var start = -90f
            val oval = RectF(left, top, left + PIE_DIAMETER, top + PIE_DIAMETER)
            pie.slices.forEachIndexed { index, slice ->
                val sweep = (slice.value / total * 360).toFloat()
                c.drawArc(oval, start, sweep, true, ReportPaints.chartFill(index))
                start += sweep
            }
        }
        var legendY = top
        legendRows.forEachIndexed { index, rowLayout ->
            canvas?.drawRect(legendX, legendY + 2f, legendX + 9f, legendY + 11f, ReportPaints.chartFill(index))
            ReportPaints.draw(canvas, rowLayout, legendX + 16f, legendY)
            legendY += rowLayout.height + 4
        }
        return max(PIE_DIAMETER, legendHeight)
    }

    fun barsHeight(): Float = 10f + BAR_CHART_HEIGHT + BAR_LABEL_BAND

    /** @return занятая высота; 0 — нечего рисовать */
    fun bars(canvas: Canvas?, bars: ReportBlock.Bars, left: Float, top: Float, width: Float): Float {
        val maxValue = bars.points.maxOfOrNull { it.value }?.takeIf { it > 0 } ?: return 0f
        val axisWidth = smallPaint.measureText(formatChartValue(maxValue.toFloat())) + 6f
        val chartLeft = left + axisWidth
        val chartRight = left + width
        val chartTop = top + 10f
        val bottom = chartTop + BAR_CHART_HEIGHT

        canvas?.let { c ->
            c.drawText(bars.valueLabel(maxValue), left, top + 6f, smallPaint)
            c.drawLine(chartLeft, chartTop, chartRight, chartTop, gridPaint)
            val middle = (chartTop + bottom) / 2
            c.drawLine(chartLeft, middle, chartRight, middle, gridPaint)
            c.drawText(formatChartValue((maxValue / 2).toFloat()), left, middle + 3f, smallPaint)
            c.drawLine(chartLeft, bottom, chartRight, bottom, axisPaint)

            val slot = (chartRight - chartLeft) / bars.points.size
            val barWidth = min(slot * 0.7f, 28f)
            // Подписи прореживаются, чтобы не налезали: не больше ~12 под осью
            val step = ceil(bars.points.size / MAX_BAR_LABELS.toFloat()).toInt().coerceAtLeast(1)
            bars.points.forEachIndexed { index, point ->
                val centerX = chartLeft + slot * index + slot / 2
                val barHeight = (point.value / maxValue * BAR_CHART_HEIGHT).toFloat()
                if (barHeight > 0) {
                    c.drawRect(centerX - barWidth / 2, bottom - barHeight, centerX + barWidth / 2, bottom, barPaint)
                }
                if (index % step == 0) {
                    val labelWidth = smallPaint.measureText(point.label)
                    c.drawText(point.label, centerX - labelWidth / 2, bottom + 10f, smallPaint)
                }
            }
        }
        return barsHeight()
    }

    /**
     * График — в PNG для DOCX. Рисуется в тех же пунктах, что на странице PDF, с масштабом
     * [scale]: при 3× картинка ~216 dpi и не мылится ни на экране, ни при печати.
     */
    fun toPng(block: ReportBlock, widthPt: Float, scale: Float = 3f): ChartImage? {
        val heightPt = when (block) {
            is ReportBlock.Pie -> pie(null, block, 0f, 0f, widthPt)
            is ReportBlock.Bars -> if (block.points.any { it.value > 0 }) barsHeight() else 0f
            else -> 0f
        }
        if (heightPt <= 0f) return null
        val bitmap = Bitmap.createBitmap(
            (widthPt * scale).toInt(),
            ((heightPt + 4f) * scale).toInt(),
            Bitmap.Config.ARGB_8888
        )
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.scale(scale, scale)
            when (block) {
                is ReportBlock.Pie -> pie(canvas, block, 0f, 2f, widthPt)
                is ReportBlock.Bars -> bars(canvas, block, 0f, 2f, widthPt)
                else -> Unit
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            return ChartImage(out.toByteArray(), widthPt, heightPt + 4f)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val PIE_DIAMETER = 130f
        const val BAR_CHART_HEIGHT = 120f
        const val BAR_LABEL_BAND = 14f
        const val MAX_BAR_LABELS = 12
    }
}
