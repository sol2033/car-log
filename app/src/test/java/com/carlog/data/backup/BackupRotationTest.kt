package com.carlog.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** «Три последние копии» — у каждого телефона свои (BUG-020) */
class BackupRotationTest {

    private val old = "0a0a0a0a"
    private val new = "ffffffff"
    private fun name(day: Int, device: String? = null): String {
        val time = "2026-12-%02d_10-00-00".format(day)
        return "CarLog_Backup_${device?.let { BackupRotation.stamp(time, it) } ?: time}.zip"
    }

    @Test
    fun `метка читается из имени, у прежних копий её нет`() {
        assertEquals(old, BackupRotation.deviceOf(name(1, old)))
        assertNull(BackupRotation.deviceOf(name(1)))
        assertNull(BackupRotation.deviceOf("чужой.zip"))
    }

    @Test
    fun `новый телефон не вытесняет копии старого`() {
        val disk = (9 downTo 5).map { name(it, new) } + (4 downTo 2).map { name(it, old) } + name(1)
        assertEquals(
            listOf(name(6, new), name(5, new)),
            BackupRotation.toDelete(disk, new, ownsUntagged = false, keep = 3)
        )
        assertEquals(emptyList<String>(), BackupRotation.toDelete(disk, old, ownsUntagged = false, keep = 3))
    }

    @Test
    fun `после обновления прежние копии этого телефона ротируются как раньше`() {
        val disk = listOf(name(4, old), name(3), name(2), name(1))
        assertEquals(listOf(name(1)), BackupRotation.toDelete(disk, old, ownsUntagged = true, keep = 3))
    }
}
