package com.carlog.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** BUG-041: английский интерфейс записывал в базу свои подписи вместо значений */
class AccidentSeverityTest {

    @Test
    fun `английские подписи из старых записей приводятся к значению`() {
        assertEquals(
            AccidentSeverity.ALL,
            listOf("Minor", "Moderate", "Serious", "Total Loss").map(AccidentSeverity::normalize)
        )
    }

    @Test
    fun `значения базы и незнакомый текст не меняются`() {
        assertEquals(AccidentSeverity.ALL, AccidentSeverity.ALL.map(AccidentSeverity::normalize))
        assertEquals("Другая", AccidentSeverity.normalize("Другая"))
    }
}
