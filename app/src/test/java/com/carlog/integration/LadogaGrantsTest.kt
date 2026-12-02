package com.carlog.integration

import org.junit.Assert.*
import org.junit.Test

class LadogaGrantsTest {
    @Test
    fun `key round trips`() {
        val grant = LadogaGrant(7, 1_700_000_000_000)
        assertEquals("7/1700000000000", grant.key)
        assertEquals(grant, LadogaGrants.parse(grant.key))
    }

    @Test
    fun `malformed keys are ignored`() {
        for (key in listOf("", "7", "7/", "/5", "a/5", "7/b", "0/5", "7/0", "-1/5", "7/5/1")) {
            assertNull(key, LadogaGrants.parse(key))
        }
        assertEquals(listOf(LadogaGrant(1, 2)), LadogaGrants.parseAll(setOf("1/2", "мусор")))
    }

    @Test
    fun `stale grants are deleted or recreated cars`() {
        val alive = LadogaGrant(1, 100)
        val deleted = LadogaGrant(2, 200)
        val recreated = LadogaGrant(3, 300)
        val cars = mapOf(1L to 100L, 3L to 301L)
        assertEquals(listOf(deleted, recreated), LadogaGrants.stale(listOf(alive, deleted, recreated), cars))
    }

    @Test
    fun `no cars makes every grant stale`() {
        val grants = listOf(LadogaGrant(1, 100), LadogaGrant(2, 200))
        assertEquals(grants, LadogaGrants.stale(grants, emptyMap()))
        assertTrue(LadogaGrants.stale(emptyList(), mapOf(1L to 100L)).isEmpty())
    }
}
