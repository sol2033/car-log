package com.carlog.presentation.components

import com.carlog.util.StoredValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.domain.model.AccidentSeverity
import com.carlog.domain.model.MaintenanceType

/**
 * Подписи значений, которые хранятся в базе по-русски. В базу уходит само значение,
 * перевод — только на экране: по значению выбираются цвет, фильтр и отчёт.
 */

/** Топливо, кузов, категории, типы документов и штрафов: см. [StoredValues] */
@Composable
fun storedLabel(value: String): String = StoredValues.labelRes(value)?.let { stringResource(it) } ?: value

private val severityLabels = mapOf(
    AccidentSeverity.MINOR to R.string.severity_minor,
    AccidentSeverity.MODERATE to R.string.severity_moderate,
    AccidentSeverity.SERIOUS to R.string.severity_serious,
    AccidentSeverity.TOTAL to R.string.severity_total
)

@Composable
fun severityLabel(severity: String): String =
    severityLabels[AccidentSeverity.normalize(severity)]?.let { stringResource(it) } ?: severity

@Composable
fun installationTypeLabel(type: String): String = when (type) {
    "Самостоятельно" -> stringResource(R.string.self_installation)
    "Сервис" -> stringResource(R.string.service_installation)
    "ДТП" -> stringResource(R.string.part_accident_label)
    else -> type
}

@Composable
fun maintenanceTypeLabel(type: MaintenanceType): String = stringResource(
    when (type) {
        MaintenanceType.REPAIR -> R.string.maintenance_type_repair
        MaintenanceType.SCHEDULED_SERVICE -> R.string.maintenance_type_scheduled_service
        MaintenanceType.MODIFICATION -> R.string.maintenance_type_modification
    }
)
