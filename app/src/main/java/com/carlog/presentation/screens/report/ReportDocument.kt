package com.carlog.presentation.screens.report

/**
 * Отчёт как последовательность блоков — без знания о страницах, шрифтах и PDF.
 *
 * Содержимое собирает [ReportComposer] (чистая функция, проверяется тестами), рисует
 * [PdfReportRenderer]. Граница нужна по правилу «логика отдельно от IO»: что попало в отчёт
 * и с какими суммами — проверяемо без устройства, а разметка страниц — нет.
 */
data class ReportDocument(
    val title: String,
    val subtitle: String,
    /** Строка внизу каждой страницы: машина и дата отчёта */
    val footer: String,
    val blocks: List<ReportBlock>
)

sealed interface ReportBlock {
    /** Заголовок модуля. Новый модуль начинается с него; если он внизу страницы — переносится */
    data class SectionTitle(val text: String) : ReportBlock

    /** Подзаголовок внутри модуля (название графика, группы) */
    data class Subtitle(val text: String) : ReportBlock

    /** Пары «показатель — значение» в две колонки */
    data class KeyValues(val rows: List<Pair<String, String>>) : ReportBlock

    /**
     * Таблица журнала. При переносе на новую страницу шапка повторяется.
     *
     * @param weights относительная ширина колонок, по числу [headers].
     * @param alignEnd колонки, прижатые вправо (суммы, пробег).
     * @param footer строка итога; null — без неё.
     */
    data class Table(
        val headers: List<String>,
        val weights: List<Float>,
        val rows: List<List<String>>,
        val alignEnd: Set<Int> = emptySet(),
        val footer: List<String>? = null
    ) : ReportBlock

    /** Круговая диаграмма с легендой «цвет — название — сумма — доля» */
    data class Pie(val slices: List<ChartPoint>) : ReportBlock

    /**
     * Столбцы по периодам. Подписи под осью прореживаются, если не помещаются.
     *
     * @param valueLabel подпись максимума оси (уже отформатирована: «12 000 ₽», «45 л»).
     */
    data class Bars(val points: List<ChartPoint>, val valueLabel: (Double) -> String) : ReportBlock

    /** Пояснение мелким шрифтом: почему модуль пуст, как считались цифры */
    data class Note(val text: String) : ReportBlock
}

/**
 * Точка графика. [formatted] — значение для легенды, уже с валютой или единицами:
 * форматирование знает сборщик, рисовальщик только раскладывает.
 */
data class ChartPoint(
    val label: String,
    val value: Double,
    val formatted: String = ""
)
