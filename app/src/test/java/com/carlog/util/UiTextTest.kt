package com.carlog.util

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.diagnostics.DiagnosticLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Тексты ошибок форм в английском интерфейсе оставались русскими */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UiTextTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    @Config(qualifiers = "en")
    fun `по-английски тексты ошибок переведены`() {
        val errors = R.string::class.java.fields.filter { it.name.startsWith("error_") }
        assertTrue(errors.size > 30)
        val russian = errors.map { context.getString(it.getInt(null)) }.filter { it.contains(Regex("[а-яА-ЯёЁ]")) }
        assertEquals(emptyList<String>(), russian)
    }

    @Test
    @Config(qualifiers = "en")
    fun `категория из базы внутри текста тоже переводится`() {
        val oil = "Масло в двигателе"
        assertTrue("Engine oil" in context.text(UiText(R.string.error_consumable_duplicate, oil)))
        assertEquals(
            "Check these values: Engine oil, Мой фильтр",
            context.text(UiText(R.string.error_check_values, args = listOf(arrayListOf(oil, "Мой фильтр"))))
        )
    }

    @Test
    @Config(qualifiers = "ru")
    fun `по-русски текст прежний`() {
        assertEquals("Обязательное поле", context.text(UiText(R.string.error_required_field)))
    }

    @Test
    fun `текст исключения уходит в журнал, а не на экран`() {
        val shown = IllegalStateException("database is locked").toUiText(R.string.error_save_failed)
        assertEquals(UiText(R.string.error_save_failed), shown)
        assertTrue(DiagnosticLog.entries().any { "database is locked" in it.toString() })
        // BUG-230: место сбоя — классом: имя файла в release-сборке всегда «SourceFile»
        assertTrue(DiagnosticLog.entries().any { Regex("UiTextTest:\\d+") in it.toString() })
    }

    @Test
    fun `причина, написанная для пользователя, показывается как есть`() {
        val reason = UiText(R.string.error_purchase_above_current)
        assertEquals(reason, UserMessageException(reason).toUiText(R.string.error_data_fix))
    }
}
