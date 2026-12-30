package com.carlog.presentation.screens.report

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import com.carlog.R
import com.carlog.util.DateUtils
import com.carlog.util.PickerDates
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Экспорт отчёта в PDF: модули, период (всё время, даты или пробег) и учёт ДТП.
 *
 * Готовый файл лежит во временной папке и отдаётся тремя путями — открыть в просмотрщике,
 * отправить (мессенджер, почта) или сохранить в выбранную папку через системный диалог.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportExportScreen(
    onNavigateBack: () -> Unit,
    viewModel: ReportExportViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    // Строки из контекста Activity — он на языке приложения, а не системы
    val strings = remember(context) { ReportStrings { id, args -> context.getString(id, *args) } }
    val language = remember(context) { context.resources.configuration.locales[0].toLanguageTag() }

    val onSaved: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            viewModel.saveTo(uri) { ok ->
                Toast.makeText(
                    context,
                    context.getString(if (ok) R.string.report_saved else R.string.report_save_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    // Тип файла у системного диалога сохранения задаётся при регистрации — по лаунчеру на формат
    val savePdf = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ReportFormat.PDF.mimeType), onSaved
    )
    val saveDocx = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ReportFormat.DOCX.mimeType), onSaved
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.report_export_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                // Приложение edge-to-edge: без отступа кнопка уходила под системную
                // навигацию (три кнопки внизу экрана). Фон панели при этом тянется под неё
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    if (state.sections.isEmpty()) {
                        Text(
                            stringResource(R.string.report_no_sections),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    val formats = ReportFormat.entries
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        formats.forEachIndexed { index, format ->
                            SegmentedButton(
                                selected = state.format == format,
                                onClick = { viewModel.setFormat(format) },
                                shape = SegmentedButtonDefaults.itemShape(index, formats.size)
                            ) {
                                Text(format.label)
                            }
                        }
                    }
                    if (state.format == ReportFormat.DOCX) {
                        Text(
                            stringResource(R.string.report_format_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    Button(
                        onClick = { viewModel.generate(strings, language) },
                        enabled = state.canGenerate,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.isGenerating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.report_generating))
                        } else {
                            Icon(
                                if (state.format == ReportFormat.PDF) Icons.Default.PictureAsPdf else Icons.Default.Description,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.report_generate, state.format.label))
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RangeCard(state, viewModel)

            SectionGroupCard(
                title = stringResource(R.string.report_group_car),
                group = ReportSectionGroup.CAR,
                state = state,
                viewModel = viewModel
            )
            SectionGroupCard(
                title = stringResource(R.string.report_group_statistics),
                group = ReportSectionGroup.STATISTICS,
                state = state,
                viewModel = viewModel
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.setIncludeAccidents(!state.includeAccidents) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(checked = state.includeAccidents, onCheckedChange = viewModel::setIncludeAccidents)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.report_include_accidents), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            stringResource(R.string.report_include_accidents_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            SectionGroupCard(
                title = stringResource(R.string.report_group_journals),
                group = ReportSectionGroup.JOURNALS,
                state = state,
                viewModel = viewModel
            )
        }
    }

    state.report?.let { report ->
        AlertDialog(
            onDismissRequest = viewModel::dismissReport,
            icon = {
                Icon(
                    if (report.format == ReportFormat.PDF) Icons.Default.PictureAsPdf else Icons.Default.Description,
                    contentDescription = null
                )
            },
            title = { Text(stringResource(R.string.report_ready)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(report.file.name, style = MaterialTheme.typography.bodyMedium)
                    // У DOCX страницы раскладывает Word при открытии — заранее их не знаем
                    report.pages?.let { pages ->
                        Text(
                            stringResource(R.string.report_pages, pages),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { openReport(context, report) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.report_open))
                    }
                    OutlinedButton(onClick = { shareReport(context, report) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.report_share))
                    }
                    OutlinedButton(onClick = {
                            when (report.format) {
                                ReportFormat.PDF -> savePdf.launch(report.file.name)
                                ReportFormat.DOCX -> saveDocx.launch(report.file.name)
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.report_save))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissReport) { Text(stringResource(R.string.close)) }
            }
        )
    }

    state.errorRes?.let { res ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(res)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.ok)) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeCard(state: ReportExportState, viewModel: ReportExportViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.report_period_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            val modes = ReportRangeMode.entries
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = state.rangeMode == mode,
                        onClick = { viewModel.setRangeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, modes.size)
                    ) {
                        Text(
                            stringResource(
                                when (mode) {
                                    ReportRangeMode.ALL_TIME -> R.string.report_range_option_all
                                    ReportRangeMode.DATES -> R.string.report_range_option_dates
                                    ReportRangeMode.MILEAGE -> R.string.report_range_option_mileage
                                }
                            )
                        )
                    }
                }
            }

            when (state.rangeMode) {
                ReportRangeMode.ALL_TIME -> Unit
                ReportRangeMode.DATES -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField(
                        label = stringResource(R.string.report_date_from),
                        date = state.dateFrom,
                        onDate = viewModel::setDateFrom,
                        modifier = Modifier.weight(1f)
                    )
                    DateField(
                        label = stringResource(R.string.report_date_to),
                        date = state.dateTo,
                        onDate = viewModel::setDateTo,
                        modifier = Modifier.weight(1f)
                    )
                }
                ReportRangeMode.MILEAGE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.mileageFrom,
                        onValueChange = viewModel::setMileageFrom,
                        label = { Text(stringResource(R.string.report_mileage_from)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = state.mileageTo,
                        onValueChange = viewModel::setMileageTo,
                        label = { Text(stringResource(R.string.report_mileage_to)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (state.range == null) {
                Text(
                    stringResource(
                        ReportFormRules.rangeError(state.rangeMode, state.mileageFrom, state.mileageTo)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun SectionGroupCard(
    title: String,
    group: ReportSectionGroup,
    state: ReportExportState,
    viewModel: ReportExportViewModel,
    extra: (@Composable () -> Unit)? = null
) {
    val sections = ReportSection.entries.filter { it.group == group }
    val allSelected = sections.all { it in state.sections }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                if (sections.size > 1) {
                    TextButton(onClick = { viewModel.setGroup(group, !allSelected) }) {
                        Text(stringResource(if (allSelected) R.string.report_select_none else R.string.report_select_all))
                    }
                }
            }
            sections.forEach { section ->
                val hint = when {
                    !section.hasMileage -> stringResource(R.string.report_no_mileage_hint)
                    section == ReportSection.LIST_CONSUMABLES -> stringResource(R.string.report_consumables_today_hint)
                    else -> null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.toggleSection(section) }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = section in state.sections, onCheckedChange = { viewModel.toggleSection(section) })
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(stringResource(section.titleRes), style = MaterialTheme.typography.bodyLarge)
                        if (hint != null) {
                            Text(
                                hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (extra != null) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Box(modifier = Modifier.padding(horizontal = 16.dp)) { extra() }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(
    label: String,
    date: LocalDate,
    onDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    var showPicker by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { showPicker = true }, modifier = modifier) {
        Text("$label ${date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}")
    }
    if (showPicker) {
        // Календарь Material3 работает в UTC — только через PickerDates (§16 техдока)
        val stored = DateUtils.startOfDayMillis(date)
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = PickerDates.toPicker(stored))
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { picked ->
                        onDate(DateUtils.toLocalDate(PickerDates.fromPicker(picked, stored)))
                    }
                    showPicker = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.cancel)) }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

private fun reportUri(context: Context, file: File) =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

private fun openReport(context: Context, report: GeneratedReport) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(reportUri(context, report.file), report.format.mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(
            context,
            context.getString(R.string.report_open_failed, report.format.label),
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun shareReport(context: Context, report: GeneratedReport) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = report.format.mimeType
        putExtra(Intent.EXTRA_STREAM, reportUri(context, report.file))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, context.getString(R.string.report_share)))
    }
}
