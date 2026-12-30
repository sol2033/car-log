package com.carlog.presentation.screens.statistics.charts

import com.carlog.util.formatNumber
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.carlog.domain.model.CostDistributionItem
import kotlin.math.cos
import kotlin.math.sin

data class PieChartData(
    val label: String,
    val value: Float,
    val color: Color
)

/**
 * Не больше [max] долей: мелкие сворачиваются в одну [otherLabel]. Просто отбросить хвост
 * нельзя — проценты круга считаются от суммы показанных долей и завышались бы.
 */
fun List<CostDistributionItem>.foldTail(max: Int, otherLabel: String): List<CostDistributionItem> {
    if (size <= max) return this
    val sorted = sortedByDescending { it.amount }
    val rest = sorted.drop(max - 1)
    return sorted.take(max - 1) + CostDistributionItem(
        category = otherLabel,
        amount = rest.sumOf { it.amount },
        percentage = rest.sumOf { it.percentage.toDouble() }.toFloat()
    )
}

/** Доля для легенды: до десятых, а ненулевая мелочь не превращается в «0%» */
internal fun pieShareText(share: Float): String {
    val percent = share * 100.0
    return if (percent > 0 && percent < 0.1) "<${formatNumber(0.1)}%" else "${formatNumber(percent)}%"
}

@Composable
fun SimplePieChart(
    data: List<PieChartData>,
    modifier: Modifier = Modifier
) {
    if (data.isEmpty()) return
    
    val total = data.sumOf { it.value.toDouble() }.toFloat()
    if (total == 0f) return
    
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            modifier = Modifier
                .size(200.dp)
                .padding(16.dp)
        ) {
            val canvasSize = size.minDimension
            val radius = canvasSize / 2
            val center = Offset(size.width / 2, size.height / 2)
            
            // Кольцо, а не круг с закрашенной серединой: та была цвета экрана и пятном лежала на карточке
            val ring = radius * 0.5f
            val middle = radius - ring / 2
            var startAngle = -90f
            
            data.forEach { item ->
                val sweepAngle = (item.value / total) * 360f
                
                drawArc(
                    color = item.color,
                    startAngle = startAngle,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = Offset(center.x - middle, center.y - middle),
                    size = Size(middle * 2, middle * 2),
                    style = Stroke(width = ring)
                )
                
                startAngle += sweepAngle
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))
        
        // Legend
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            data.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Canvas(modifier = Modifier.size(16.dp)) {
                            drawCircle(color = item.color)
                        }
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        text = pieShareText(item.value / total),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
