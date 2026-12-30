package com.carlog.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Русский текст, зашитый в код экрана, в английском интерфейсе остаётся русским (BUG-031).
 * Допустимы только значения, которые так и лежат в базе: по ним выбирают, а не показывают.
 */
class ScreenTextsTest {

    private val stored = setOf(
        // ДТП, установка, топливо
        "Незначительная", "Средняя", "Серьезная", "Тотальная", "Самостоятельно", "Сервис", "ДТП",
        "Бензин", "Дизель", "Электро", "Электр", "Метан", "Пропан", "АИ",
        "бензин", "дизель", "электро", "газ", "пропан", "метан",
        // Пометка, которую форма ДТП пишет в заметки запчасти и потом узнаёт по началу
        "Установлена после ДТП "
    )

    // Экран выбора языка двуязычный намеренно; остальные сами выбирают язык подписи
    private val bilingual = setOf(
        "LanguageSelectionScreen.kt", "SettingsScreen.kt", "StatisticsLabels.kt", "RepairsCumulative.kt"
    )

    @Test
    fun `на экранах нет русского текста мимо ресурсов`() {
        val sources = File("src/main/java/com/carlog/presentation")
        // Правила форм выбирают тексты ошибок, которые экран показывает как есть
        val rules = listOf("domain/model", "util").flatMap { File("src/main/java/com/carlog/$it").walk() }
            .filter { it.name.endsWith("FormRules.kt") || it.name == "NumberInput.kt" }
        val literal = Regex(""""((?:[^"\\]|\\.)*[а-яА-ЯёЁ](?:[^"\\]|\\.)*)"""")
        val found = (sources.walk() + rules)
            .filter { it.extension == "kt" && it.name !in bilingual }
            .flatMap { file ->
                file.readText()
                    .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
                    .lines().map { it.replace(Regex("(?<!:)//.*"), "") }
                    .flatMap { line -> literal.findAll(line).map { it.groupValues[1] } }
                    .filter { it !in stored }
                    .map { "${file.name}: $it" }
            }.toList()

        assertEquals(emptyList<String>(), found)
        assertEquals("папка с экранами найдена", true, sources.isDirectory)
        assertEquals("правила форм найдены", true, rules.size >= 5)
    }
}
