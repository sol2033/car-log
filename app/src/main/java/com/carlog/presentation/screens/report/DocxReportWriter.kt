package com.carlog.presentation.screens.report

import java.io.OutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Картинка графика для DOCX: PNG и размер, в котором её показать (пункты) */
class ChartImage(val png: ByteArray, val widthPt: Float, val heightPt: Float)

/**
 * Пишет [ReportDocument] в DOCX (Office Open XML) — без сторонних библиотек.
 *
 * DOCX — это zip с XML-файлами, и того, что нужно отчёту, немного: абзацы со стилями,
 * таблицы и картинки. Apache POI для этого весил бы вдвое больше всего приложения
 * и плохо уживается с R8, поэтому разметка собирается здесь вручную.
 *
 * Что получает пользователь: заголовки — встроенные стили Word «Заголовок 1/2» (работают
 * навигация и оглавление), журналы — настоящие таблицы с повтором шапки на каждой странице,
 * номер страницы — поле Word в колонтитуле. Графики — картинками: нативная диаграмма Word
 * требует вложенной книги Excel, а картинку рисует тот же [ReportChartPainter], что и PDF.
 *
 * Сам класс не зависит от Android (картинки даёт [chartImage]) — проверяется JVM-тестами.
 * ⚠️ Word строг к **порядку** элементов внутри `pPr`, `rPr`, `tblPr`, `tcPr`, `sectPr`:
 * нарушение — и файл открывается с «Найдено содержимое, которое не удалось прочитать».
 *
 * @param pageLabelTemplate подпись номера страницы с метками [PAGE_MARK] и [PAGES_MARK].
 * @param language язык текста для проверки орфографии в Word: «ru-RU», «en-US».
 * @param chartImage график в картинку шириной в пунктах; null — графика не будет.
 */
class DocxReportWriter(
    private val pageLabelTemplate: String,
    private val language: String,
    private val chartImage: (block: ReportBlock, widthPt: Float) -> ChartImage?,
    private val created: Instant = Instant.now()
) {

    fun write(document: ReportDocument, out: OutputStream) {
        val images = mutableListOf<ChartImage>()
        val body = buildBody(document, images)

        ZipOutputStream(out).use { zip ->
            zip.entry("[Content_Types].xml", contentTypes())
            zip.entry("_rels/.rels", rootRels())
            zip.entry("docProps/core.xml", coreProperties(document.title))
            zip.entry("word/document.xml", documentXml(body))
            zip.entry("word/styles.xml", stylesXml())
            zip.entry("word/footer1.xml", footerXml(document.footer))
            zip.entry("word/_rels/document.xml.rels", documentRels(images.size))
            images.forEachIndexed { index, image ->
                zip.putNextEntry(ZipEntry("word/media/chart${index + 1}.png"))
                zip.write(image.png)
                zip.closeEntry()
            }
        }
    }

    // region тело документа

    private fun buildBody(document: ReportDocument, images: MutableList<ChartImage>): String {
        val xml = StringBuilder()
        xml.paragraph(document.title, style = "Title")
        xml.paragraph(document.subtitle, style = "Subtitle")
        document.blocks.forEach { block ->
            when (block) {
                is ReportBlock.SectionTitle -> xml.paragraph(block.text, style = "Heading1")
                is ReportBlock.Subtitle -> xml.paragraph(block.text, style = "Heading2")
                is ReportBlock.Note -> xml.paragraph(block.text, style = "Note")
                is ReportBlock.KeyValues -> xml.keyValues(block.rows)
                is ReportBlock.Table -> xml.table(block)
                is ReportBlock.Pie, is ReportBlock.Bars -> {
                    val image = chartImage(block, CONTENT_WIDTH_PT) ?: return@forEach
                    images += image
                    xml.picture(image, images.size)
                }
            }
        }
        return xml.toString()
    }

    private fun StringBuilder.paragraph(
        text: String,
        style: String? = null,
        alignEnd: Boolean = false,
        bold: Boolean = false
    ) {
        append("<w:p>")
        if (style != null || alignEnd) {
            append("<w:pPr>")
            style?.let { append("<w:pStyle w:val=\"").append(it).append("\"/>") }
            if (alignEnd) append("<w:jc w:val=\"right\"/>")
            append("</w:pPr>")
        }
        textRun(text, bold)
        append("</w:p>")
    }

    /** Текст с переводами строк: в Word это разрывы `w:br` внутри одного абзаца */
    private fun StringBuilder.textRun(text: String, bold: Boolean = false) {
        if (text.isEmpty()) return
        append("<w:r>")
        if (bold) append("<w:rPr><w:b/></w:rPr>")
        text.split('\n').forEachIndexed { index, line ->
            if (index > 0) append("<w:br/>")
            append("<w:t xml:space=\"preserve\">").append(escape(line)).append("</w:t>")
        }
        append("</w:r>")
    }

    private fun StringBuilder.keyValues(rows: List<Pair<String, String>>) {
        if (rows.isEmpty()) return
        val widths = listOf(CONTENT_WIDTH_TWIPS * 42 / 100, CONTENT_WIDTH_TWIPS - CONTENT_WIDTH_TWIPS * 42 / 100)
        tableStart(widths, borders = false)
        rows.forEach { (label, value) ->
            append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
            cell(widths[0], label, style = "KeyLabel")
            cell(widths[1], value, style = "KeyValue")
            append("</w:tr>")
        }
        append("</w:tbl>")
        spacer()
    }

    private fun StringBuilder.table(table: ReportBlock.Table) {
        val totalWeight = table.weights.sum()
        val widths = table.weights.map { (CONTENT_WIDTH_TWIPS * it / totalWeight).toInt() }
        tableStart(widths, borders = true)

        // Шапка повторяется Word'ом на каждой странице — как в PDF
        append("<w:tr><w:trPr><w:cantSplit/><w:tblHeader/></w:trPr>")
        table.headers.forEachIndexed { i, text ->
            cell(widths[i], text, style = "TableText", fill = HEADER_FILL, bold = true, alignEnd = i in table.alignEnd)
        }
        append("</w:tr>")

        table.rows.forEachIndexed { index, row ->
            append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
            row.forEachIndexed { i, text ->
                cell(
                    widths[i], text, style = "TableText",
                    fill = if (index % 2 == 1) ZEBRA_FILL else null,
                    alignEnd = i in table.alignEnd
                )
            }
            append("</w:tr>")
        }

        table.footer?.let { footer ->
            append("<w:tr><w:trPr><w:cantSplit/></w:trPr>")
            footer.forEachIndexed { i, text ->
                cell(widths[i], text, style = "TableText", bold = true, alignEnd = i in table.alignEnd, topRule = true)
            }
            append("</w:tr>")
        }
        append("</w:tbl>")
        spacer()
    }

    private fun StringBuilder.tableStart(widths: List<Int>, borders: Boolean) {
        append("<w:tbl><w:tblPr>")
        append("<w:tblW w:w=\"").append(widths.sum()).append("\" w:type=\"dxa\"/>")
        append("<w:tblBorders>")
        // Порядок сторон в tblBorders задан схемой: top, left, bottom, right, insideH, insideV
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { side ->
            if (borders) {
                append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"").append(BORDER_COLOR).append("\"/>")
            } else {
                append("<w:").append(side).append(" w:val=\"nil\"/>")
            }
        }
        append("</w:tblBorders>")
        append("<w:tblLayout w:type=\"fixed\"/>")
        append("<w:tblCellMar><w:left w:w=\"70\" w:type=\"dxa\"/><w:right w:w=\"70\" w:type=\"dxa\"/></w:tblCellMar>")
        append("</w:tblPr><w:tblGrid>")
        widths.forEach { append("<w:gridCol w:w=\"").append(it).append("\"/>") }
        append("</w:tblGrid>")
    }

    private fun StringBuilder.cell(
        width: Int,
        text: String,
        style: String,
        fill: String? = null,
        bold: Boolean = false,
        alignEnd: Boolean = false,
        topRule: Boolean = false
    ) {
        append("<w:tc><w:tcPr>")
        append("<w:tcW w:w=\"").append(width).append("\" w:type=\"dxa\"/>")
        if (topRule) {
            append("<w:tcBorders><w:top w:val=\"single\" w:sz=\"8\" w:space=\"0\" w:color=\"").append(RULE_COLOR).append("\"/></w:tcBorders>")
        }
        fill?.let { append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(it).append("\"/>") }
        append("</w:tcPr>")
        // Ячейка обязана содержать хотя бы один абзац — даже пустая
        paragraph(text, style = style, alignEnd = alignEnd, bold = bold)
        append("</w:tc>")
    }

    /**
     * Пустой абзац после таблицы: две таблицы подряд Word склеил бы в одну, а таблица
     * последней перед `sectPr` — повод для «восстановления» документа.
     */
    private fun StringBuilder.spacer() = append("<w:p><w:pPr><w:pStyle w:val=\"Spacer\"/></w:pPr></w:p>")

    private fun StringBuilder.picture(image: ChartImage, number: Int) {
        val cx = (image.widthPt * EMU_PER_PT).toLong()
        val cy = (image.heightPt * EMU_PER_PT).toLong()
        append("<w:p><w:pPr><w:pStyle w:val=\"Chart\"/></w:pPr><w:r><w:drawing>")
        append("<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
        append("<wp:extent cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/>")
        append("<wp:docPr id=\"").append(number).append("\" name=\"Chart ").append(number).append("\"/>")
        append("<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>")
        append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
        append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"").append(number).append("\" name=\"chart").append(number).append(".png\"/>")
        append("<pic:cNvPicPr/></pic:nvPicPr>")
        append("<pic:blipFill><a:blip r:embed=\"").append(imageRelId(number)).append("\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
        append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"").append(cx).append("\" cy=\"").append(cy).append("\"/></a:xfrm>")
        append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>")
        append("</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
    }

    // endregion

    // region части пакета

    private fun documentXml(body: String) = XML_HEADER +
        "<w:document xmlns:w=\"$NS_W\" xmlns:r=\"$NS_R\" xmlns:wp=\"$NS_WP\" xmlns:a=\"$NS_A\" xmlns:pic=\"$NS_PIC\">" +
        "<w:body>" + body +
        // sectPr — последний элемент тела, колонтитул в нём первым (порядок схемы)
        "<w:sectPr><w:footerReference w:type=\"default\" r:id=\"$FOOTER_REL\"/>" +
        "<w:pgSz w:w=\"$PAGE_WIDTH_TWIPS\" w:h=\"$PAGE_HEIGHT_TWIPS\"/>" +
        "<w:pgMar w:top=\"$MARGIN_TWIPS\" w:right=\"$MARGIN_TWIPS\" w:bottom=\"$MARGIN_TWIPS\" w:left=\"$MARGIN_TWIPS\" " +
        "w:header=\"425\" w:footer=\"425\" w:gutter=\"0\"/>" +
        "</w:sectPr></w:body></w:document>"

    /** «Car Log · Lada Vesta · дата» слева, «Стр. 2 из 5» справа — полями Word */
    private fun footerXml(footer: String): String {
        val xml = StringBuilder()
        xml.append(XML_HEADER).append("<w:ftr xmlns:w=\"$NS_W\" xmlns:r=\"$NS_R\"><w:p><w:pPr><w:pStyle w:val=\"Footer\"/>")
        xml.append("<w:tabs><w:tab w:val=\"right\" w:pos=\"").append(CONTENT_WIDTH_TWIPS).append("\"/></w:tabs></w:pPr>")
        xml.textRun(footer)
        xml.append("<w:r><w:tab/></w:r>")
        // Шаблон подписи делится по меткам: текст между ними — обычные прогоны, метки — поля
        Regex("(${Regex.escape(PAGE_MARK)}|${Regex.escape(PAGES_MARK)})").let { marks ->
            var last = 0
            marks.findAll(pageLabelTemplate).forEach { match ->
                xml.textRun(pageLabelTemplate.substring(last, match.range.first))
                xml.field(if (match.value == PAGE_MARK) "PAGE" else "NUMPAGES")
                last = match.range.last + 1
            }
            xml.textRun(pageLabelTemplate.substring(last))
        }
        xml.append("</w:p></w:ftr>")
        return xml.toString()
    }

    private fun StringBuilder.field(instruction: String) {
        append("<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>")
        append("<w:r><w:instrText xml:space=\"preserve\"> ").append(instruction).append(" </w:instrText></w:r>")
        append("<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>")
        append("<w:r><w:t>1</w:t></w:r>")
        append("<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>")
    }

    private fun stylesXml() = XML_HEADER +
        "<w:styles xmlns:w=\"$NS_W\">" +
        "<w:docDefaults><w:rPrDefault><w:rPr>" +
        "<w:rFonts w:ascii=\"$FONT\" w:hAnsi=\"$FONT\" w:eastAsia=\"$FONT\" w:cs=\"$FONT\"/>" +
        "<w:color w:val=\"212121\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>" +
        "<w:lang w:val=\"${escape(language)}\"/>" +
        "</w:rPr></w:rPrDefault>" +
        "<w:pPrDefault><w:pPr><w:spacing w:after=\"60\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault>" +
        "</w:docDefaults>" +
        style("Normal", "Normal", default = true) +
        style("Title", "Title", pPr = "<w:spacing w:after=\"60\"/>", rPr = "<w:b/><w:sz w:val=\"40\"/><w:szCs w:val=\"40\"/>") +
        style("Subtitle", "Subtitle", pPr = "<w:spacing w:after=\"240\"/>", rPr = "<w:color w:val=\"616161\"/><w:sz w:val=\"19\"/>") +
        style(
            "Heading1", "heading 1",
            pPr = "<w:keepNext/><w:pBdr><w:bottom w:val=\"single\" w:sz=\"8\" w:space=\"2\" w:color=\"$ACCENT_COLOR\"/></w:pBdr>" +
                "<w:spacing w:before=\"360\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/>",
            rPr = "<w:b/><w:color w:val=\"$ACCENT_COLOR\"/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/>"
        ) +
        style(
            "Heading2", "heading 2",
            pPr = "<w:keepNext/><w:spacing w:before=\"200\" w:after=\"80\"/><w:outlineLvl w:val=\"1\"/>",
            rPr = "<w:b/><w:sz w:val=\"21\"/><w:szCs w:val=\"21\"/>"
        ) +
        style("Note", "Report Note", pPr = "<w:spacing w:after=\"120\"/>", rPr = "<w:i/><w:color w:val=\"616161\"/><w:sz w:val=\"16\"/>") +
        style("TableText", "Report Table Text", pPr = "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/>", rPr = "<w:sz w:val=\"17\"/><w:szCs w:val=\"17\"/>") +
        style("KeyLabel", "Report Key", pPr = "<w:spacing w:after=\"20\"/>", rPr = "<w:color w:val=\"616161\"/>") +
        style("KeyValue", "Report Value", pPr = "<w:spacing w:after=\"20\"/>") +
        style("Spacer", "Report Spacer", pPr = "<w:spacing w:after=\"0\" w:line=\"200\" w:lineRule=\"exact\"/>", rPr = "<w:sz w:val=\"8\"/>") +
        // Абзац с картинкой графика; подзаголовок перед ним держится с ним (keepNext)
        style("Chart", "Report Chart", pPr = "<w:spacing w:after=\"160\"/>") +
        style("Footer", "footer", rPr = "<w:color w:val=\"616161\"/><w:sz w:val=\"15\"/>") +
        "</w:styles>"

    /** Порядок внутри w:style задан схемой: name, basedOn, qFormat, pPr, rPr */
    private fun style(id: String, name: String, default: Boolean = false, pPr: String = "", rPr: String = ""): String {
        val xml = StringBuilder("<w:style w:type=\"paragraph\" w:styleId=\"").append(id).append("\"")
        if (default) xml.append(" w:default=\"1\"")
        xml.append("><w:name w:val=\"").append(name).append("\"/>")
        if (!default) xml.append("<w:basedOn w:val=\"Normal\"/>")
        xml.append("<w:qFormat/>")
        if (pPr.isNotEmpty()) xml.append("<w:pPr>").append(pPr).append("</w:pPr>")
        if (rPr.isNotEmpty()) xml.append("<w:rPr>").append(rPr).append("</w:rPr>")
        return xml.append("</w:style>").toString()
    }

    private fun contentTypes() = XML_HEADER +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Default Extension=\"png\" ContentType=\"image/png\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
        "<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>" +
        "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
        "</Types>"

    private fun rootRels() = XML_HEADER +
        "<Relationships xmlns=\"$NS_PACKAGE_RELS\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
        "</Relationships>"

    private fun documentRels(imageCount: Int): String {
        val xml = StringBuilder(XML_HEADER).append("<Relationships xmlns=\"$NS_PACKAGE_RELS\">")
        xml.append("<Relationship Id=\"$STYLES_REL\" Type=\"$NS_R/styles\" Target=\"styles.xml\"/>")
        xml.append("<Relationship Id=\"$FOOTER_REL\" Type=\"$NS_R/footer\" Target=\"footer1.xml\"/>")
        (1..imageCount).forEach { number ->
            xml.append("<Relationship Id=\"").append(imageRelId(number)).append("\" Type=\"$NS_R/image\" Target=\"media/chart")
                .append(number).append(".png\"/>")
        }
        return xml.append("</Relationships>").toString()
    }

    private fun coreProperties(title: String) = XML_HEADER +
        "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
        "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
        "<dc:title>${escape(title)}</dc:title><dc:creator>Car Log</dc:creator>" +
        "<dcterms:created xsi:type=\"dcterms:W3CDTF\">${created.truncatedTo(ChronoUnit.SECONDS)}</dcterms:created>" +
        "</cp:coreProperties>"

    private fun imageRelId(number: Int) = "rIdChart$number"

    private fun ZipOutputStream.entry(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    // endregion

    companion object {
        const val MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

        const val PAGE_MARK = "{PAGE}"
        const val PAGES_MARK = "{PAGES}"

        // A4 в twips (1/20 пункта); поля 1,5 см
        private const val PAGE_WIDTH_TWIPS = 11906
        private const val PAGE_HEIGHT_TWIPS = 16838
        private const val MARGIN_TWIPS = 850
        const val CONTENT_WIDTH_TWIPS = PAGE_WIDTH_TWIPS - 2 * MARGIN_TWIPS
        /** Ширина текста страницы в пунктах — под неё рисуются картинки графиков */
        const val CONTENT_WIDTH_PT = CONTENT_WIDTH_TWIPS / 20f
        private const val EMU_PER_PT = 12_700

        private const val FONT = "Arial"
        private const val ACCENT_COLOR = "1565C0"
        private const val BORDER_COLOR = "BDBDBD"
        private const val RULE_COLOR = "757575"
        private const val HEADER_FILL = "E3EBF6"
        private const val ZEBRA_FILL = "F6F7F9"

        private const val STYLES_REL = "rIdStyles"
        private const val FOOTER_REL = "rIdFooter1"

        private const val XML_HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val NS_WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
        private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
        private const val NS_PIC = "http://schemas.openxmlformats.org/drawingml/2006/picture"
        private const val NS_PACKAGE_RELS = "http://schemas.openxmlformats.org/package/2006/relationships"

        /**
         * Экранирование для XML 1.0. Управляющие символы (кроме табуляции) в XML запрещены
         * вовсе — один такой в заметке пользователя, и Word не откроет файл. Их выбрасываем.
         */
        internal fun escape(text: String): String {
            val out = StringBuilder(text.length)
            text.forEach { c ->
                when {
                    c == '&' -> out.append("&amp;")
                    c == '<' -> out.append("&lt;")
                    c == '>' -> out.append("&gt;")
                    c == '"' -> out.append("&quot;")
                    c == '\t' -> out.append(' ')
                    c < ' ' -> Unit
                    c == '￾' || c == '￿' -> Unit
                    else -> out.append(c)
                }
            }
            return out.toString()
        }
    }
}
