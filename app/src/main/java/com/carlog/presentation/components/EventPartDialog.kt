package com.carlog.presentation.components

import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.MaintenanceType
import com.carlog.domain.model.QuantityPriceInput

/**
 * Окно добавления или редактирования запчасти внутри события (обслуживание, ДТП).
 *
 * Одно на оба раздела: раньше в ДТП был свой диалог с тремя полями, а в обслуживании —
 * строка с названием и ценой, из-за чего производителя и артикул приходилось дозаполнять
 * потом в самой карточке запчасти.
 *
 * Фото копируются в хранилище сразу при выборе; если пользователь откажется от события,
 * файлы подчистит вызывающая сторона (`orphanPhotosToDelete`).
 *
 * @param showTypeToggle показывать ли выбор «Ремонт / Тюнинг». В ДТП не показывается: там
 * запчасти относятся к аварии, а не к обслуживанию.
 * @param showVisibilityToggle показывать ли галочку «Показывать в разделе „Запчасти"».
 * Включена и в обслуживании, и в ДТП: мелочь вроде клипс и герметика незачем тащить
 * в модуль «Запчасти», а стоимость события и привязка к нему от этого не меняются.
 * @param initial редактируемая позиция; null — добавление новой.
 * @param onPhotoDiscarded фото убрали из этого окна — файл больше не нужен, если он не
 * принадлежит уже сохранённой записи.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventPartDialog(
    initial: EventPart?,
    onDismiss: () -> Unit,
    onConfirm: (EventPart) -> Unit,
    onPhotoDiscarded: (String) -> Unit = {},
    showVisibilityToggle: Boolean = false,
    showTypeToggle: Boolean = false
) {
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var manufacturer by rememberSaveable { mutableStateOf(initial?.manufacturer ?: "") }
    var partNumber by rememberSaveable { mutableStateOf(initial?.partNumber ?: "") }
    var priceInput by rememberSaveable(stateSaver = QuantityPriceInputSaver) {
        mutableStateOf(QuantityPriceInput.fromSaved(initial?.price, initial?.quantity ?: 1))
    }
    var notes by rememberSaveable { mutableStateOf(initial?.notes ?: "") }
    var photos by rememberSaveable { mutableStateOf(initial?.photosPaths ?: emptyList()) }
    var showInPartsList by rememberSaveable { mutableStateOf(initial?.showInPartsList ?: true) }
    var maintenanceType by rememberSaveable {
        mutableStateOf(initial?.maintenanceType ?: MaintenanceType.REPAIR)
    }

    var nameTouched by rememberSaveable { mutableStateOf(false) }
    var priceTouched by rememberSaveable { mutableStateOf(false) }

    val priceValue = priceInput.total
    val nameError = nameTouched && name.isBlank()
    // Ноль допустим: деталь подарили или поставили по гарантии
    val priceError = priceTouched && (priceValue == null || priceValue < 0)
    val canConfirm = name.isNotBlank() && priceValue != null && priceValue >= 0

    // Файл копируется в хранилище сразу при выборе. Закрыли окно без сохранения — добавленные
    // здесь файлы ничьи; фото, убранные из позиции, наоборот, остаются при ней
    val saved = initial?.photosPaths.orEmpty()
    val dismiss = {
        (photos - saved.toSet()).forEach(onPhotoDiscarded)
        onDismiss()
    }

    // Второе касание, пока окно закрывается, добавляло вторую такую же позицию
    var confirmed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = dismiss,
        properties = EntryDialogProperties,
        title = {
            Text(
                stringResource(
                    if (initial == null) R.string.event_part_add_title
                    else R.string.event_part_edit_title
                )
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; nameTouched = true },
                    label = { Text(stringResource(R.string.event_part_name)) },
                    isError = nameError,
                    supportingText = if (nameError) {
                        { Text(stringResource(R.string.error_required_field)) }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = manufacturer,
                    onValueChange = { manufacturer = it },
                    label = { Text(stringResource(R.string.event_part_manufacturer)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = partNumber,
                    onValueChange = { partNumber = it },
                    label = { Text(stringResource(R.string.event_part_number)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                QuantityPriceFields(
                    value = priceInput,
                    onValueChange = {
                        if (it.price != priceInput.price) priceTouched = true
                        priceInput = it
                    },
                    priceLabel = stringResource(R.string.event_part_price),
                    priceError = if (priceError) stringResource(R.string.error_required_field) else null,
                    modifier = Modifier.fillMaxWidth()
                )

                // Ремонт или тюнинг — у каждой позиции свой: за один заезд могут и починить
                // сломанное, и поставить допоборудование
                if (showTypeToggle) {
                    PartTypeSelector(maintenanceType) { maintenanceType = it }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.event_part_notes)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                if (showVisibilityToggle) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showInPartsList = !showInPartsList },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = showInPartsList,
                            onCheckedChange = { showInPartsList = it }
                        )
                        Text(
                            text = stringResource(R.string.event_part_show_in_list),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }

                    if (!showInPartsList) {
                        Text(
                            text = stringResource(R.string.event_part_hidden_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.attachments_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                AttachmentsPicker(
                    attachments = photos,
                    onAdd = { path -> photos = photos + path },
                    onRemove = { path ->
                        photos = photos - path
                        if (path !in saved) onPhotoDiscarded(path)
                    },
                    tileSize = 72.dp
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = {
                    if (confirmed) return@TextButton
                    confirmed = true
                    (saved - photos.toSet()).forEach(onPhotoDiscarded)
                    onConfirm(
                        EventPart(
                            name = name.trim(),
                            manufacturer = manufacturer.trim(),
                            partNumber = partNumber.trim(),
                            price = priceValue ?: 0.0,
                            quantity = priceInput.quantity,
                            notes = notes.trim(),
                            photosPaths = photos,
                            showInPartsList = showInPartsList,
                            maintenanceType = maintenanceType,
                            partId = initial?.partId
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/**
 * «Тип работы» запчасти — в окне позиции и под общей суммой запчастей. ТО есть среди вариантов,
 * только пока оно и выбрано: у старой записи нельзя молча показать другой тип.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartTypeSelector(selected: MaintenanceType, onSelect: (MaintenanceType) -> Unit) {
    val types = if (selected in PART_TYPES) PART_TYPES else listOf(selected) + PART_TYPES
    Column {
        Text(
            text = stringResource(R.string.event_part_type),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            types.forEachIndexed { index, type ->
                SegmentedButton(
                    selected = selected == type,
                    onClick = { onSelect(type) },
                    shape = SegmentedButtonDefaults.itemShape(index, types.size)
                ) {
                    Text(maintenanceTypeLabel(type))
                }
            }
        }
    }
}

/** Типы, которые может иметь запчасть события. ТО задаётся расходниками, а не запчастью */
private val PART_TYPES = listOf(MaintenanceType.REPAIR, MaintenanceType.MODIFICATION)
