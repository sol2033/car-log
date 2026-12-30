package com.carlog.presentation.screens.statistics.charts

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.line.lineChart
import com.patrykandpatrick.vico.compose.chart.line.lineSpec
import com.patrykandpatrick.vico.compose.component.lineComponent
import com.patrykandpatrick.vico.compose.component.shapeComponent
import com.patrykandpatrick.vico.compose.component.textComponent
import com.patrykandpatrick.vico.compose.style.ProvideChartStyle
import com.patrykandpatrick.vico.core.axis.AxisItemPlacer
import com.patrykandpatrick.vico.core.axis.AxisPosition
import com.patrykandpatrick.vico.core.axis.formatter.AxisValueFormatter
import com.patrykandpatrick.vico.core.component.shape.Shapes
import com.patrykandpatrick.vico.core.entry.entryModelOf
import com.patrykandpatrick.vico.core.entry.entryOf

data class LineChartData(
    val label: String,
    val value: Float
)

@Composable
fun VicoLineChart(
    data: List<LineChartData>,
    modifier: Modifier = Modifier,
    lineColor: Color = Color.Unspecified,
    showYAxis: Boolean = true
) {
    if (data.isEmpty()) return
    
    val chartEntryModel = remember(data) {
        val entries = data.mapIndexed { index, item -> 
            entryOf(index.toFloat(), item.value.toFloat())
        }
        entryModelOf(entries)
    }
    
    val bottomAxisValueFormatter = remember(data) {
        AxisValueFormatter<AxisPosition.Horizontal.Bottom> { value, _ ->
            val index = value.toInt()
            if (index >= 0 && index < data.size) {
                data[index].label
            } else {
                ""
            }
        }
    }
    
    val startAxisValueFormatter = AxisValueFormatter<AxisPosition.Vertical.Start> { value, _ ->
        // Компактный формат (1.2k, 3.4M) — длинные числа не наезжают на график
        formatChartValue(value)
    }

    // Прореживаем подписи и поворачиваем их, когда точек много, чтобы не накладывались
    val labelStep = labelSpacingStep(data.size)
    val labelRotation = if (data.size > 6) 45f else 0f

    val textColor = MaterialTheme.colorScheme.onSurface
    val axisLineColor = MaterialTheme.colorScheme.onSurfaceVariant

    val lineChartConfig = if (data.size == 1) {
        // Линию по одной точке не провести — без маркера график выглядел пустым
        val color = if (lineColor != Color.Unspecified) lineColor else MaterialTheme.colorScheme.primary
        lineChart(
            lines = listOf(
                lineSpec(
                    lineColor = color,
                    point = shapeComponent(shape = Shapes.pillShape, color = color),
                    pointSize = 10.dp
                )
            )
        )
    } else if (lineColor != Color.Unspecified) {
        lineChart(lines = listOf(lineSpec(lineColor = lineColor)))
    } else {
        lineChart()
    }

    Box(modifier = modifier) {
        ProvideChartStyle {
            Chart(
                chart = lineChartConfig,
                model = chartEntryModel,
                startAxis = if (showYAxis) rememberStartAxis(
                    valueFormatter = startAxisValueFormatter,
                    label = textComponent(
                        color = textColor
                    ),
                    axis = lineComponent(
                        color = axisLineColor,
                        thickness = 0.5.dp
                    ),
                    tick = lineComponent(
                        color = axisLineColor,
                        thickness = 0.5.dp
                    )
                ) else null,
                bottomAxis = rememberBottomAxis(
                    valueFormatter = bottomAxisValueFormatter,
                    guideline = null,
                    labelRotationDegrees = labelRotation,
                    itemPlacer = AxisItemPlacer.Horizontal.default(spacing = labelStep),
                    label = textComponent(
                        color = textColor
                    ),
                    axis = lineComponent(
                        color = axisLineColor,
                        thickness = 0.5.dp
                    ),
                    tick = lineComponent(
                        color = axisLineColor,
                        thickness = 0.5.dp
                    )
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
            )
        }
    }
}

