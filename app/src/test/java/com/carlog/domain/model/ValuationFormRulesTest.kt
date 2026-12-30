package com.carlog.domain.model

import com.carlog.util.UiText
import com.carlog.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Форма оценки рыночной стоимости (1.5.0, §9 бизнес-логики) */
class ValuationFormRulesTest {

    @Test
    fun `своя оценка обязательна и больше нуля`() {
        assertEquals(UiText(R.string.error_required_field), ValuationFormRules.estimateError(" "))
        assertEquals(UiText(R.string.error_positive_amount), ValuationFormRules.estimateError("0"))
        assertEquals(UiText(R.string.error_positive_amount), ValuationFormRules.estimateError("abc"))
        assertNull(ValuationFormRules.estimateError("1 250 000,50"))
    }

    @Test
    fun `диапазон рынка необязателен, но начатый — с обеими границами`() {
        assertNull(ValuationFormRules.marketMinError("", ""))
        assertNull(ValuationFormRules.marketMaxError("", ""))
        assertEquals(UiText(R.string.error_market_both), ValuationFormRules.marketMaxError("800000", ""))
        assertEquals(UiText(R.string.error_market_both), ValuationFormRules.marketMinError("", "900000"))
    }

    @Test
    fun `нижняя граница не больше верхней, равные — можно`() {
        assertEquals(UiText(R.string.error_market_max_below_min), ValuationFormRules.marketMaxError("900000", "800000"))
        assertNull(ValuationFormRules.marketMaxError("800000", "800000"))
        assertEquals(UiText(R.string.error_positive_amount), ValuationFormRules.marketMinError("-1", "5"))
    }

    @Test
    fun `дата оценки — не в будущем`() {
        val today = LocalDate.of(2026, 5, 1)
        assertNull(ValuationFormRules.dateError(today, today))
        assertEquals(UiText(R.string.error_date_future), ValuationFormRules.dateError(today.plusDays(1), today))
        assertEquals(UiText(R.string.error_required_field), ValuationFormRules.dateError(null, today))
    }
}
