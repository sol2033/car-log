package com.carlog.integration

import com.carlog.BuildConfig
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LadogaContractTest {
    private fun schemaDir(): File {
        val relative = "schemas/com.carlog.data.local.CarLogDatabase"
        return listOf(File(relative), File("app/$relative")).first { it.isDirectory }
    }

    /** Текущая версия БД — последняя экспортированная схема Room. */
    private fun currentSchemaVersion(): Int =
        requireNotNull(schemaDir().listFiles()).mapNotNull { it.nameWithoutExtension.toIntOrNull() }.max()

    @Test
    fun `diagnostic projection preserves service links and part failures`() {
        val consumables = LadogaSnapshot.columns.getValue("consumables").split(',')
        assertTrue("legacy reverse link", "linkedMaintenanceId" in consumables)
        val parts = LadogaSnapshot.columns.getValue("parts").split(',')
        assertTrue(parts.containsAll(listOf("isBroken", "breakdownDate", "breakdownMileage")))
        val events = LadogaSnapshot.columns.getValue("breakdowns").split(',')
        assertTrue(events.containsAll(listOf("brokenPartId", "brokenPartName")))
    }

    @Test
    fun `all projected columns exist in current Room schema`() {
        val file = File(schemaDir(), "${currentSchemaVersion()}.json")
        val schema = Gson().fromJson(file.readText(), JsonObject::class.java)
        val entities = schema.getAsJsonObject("database").getAsJsonArray("entities")
            .associate { element ->
                val entity = element.asJsonObject
                entity.get("tableName").asString to entity.getAsJsonArray("fields")
                    .map { it.asJsonObject.get("columnName").asString }.toSet()
            }
        for ((table, projection) in LadogaSnapshot.columns.toList() + ("cars" to LadogaSnapshot.selectionColumns)) {
            val known = requireNotNull(entities[table]) { table }
            for (column in projection.split(',')) assertTrue("$table.$column", column in known)
        }
    }

    @Test
    fun `Ladoga backup import supports current schema version`() {
        assertEquals(
            "Версия БД поднята: обнови проверку PRAGMA user_version в car_tuner " +
                "(vazlab/lib/services/car_log_service.dart) и LadogaSnapshot.LADOGA_MAX_SCHEMA_VERSION",
            LadogaSnapshot.LADOGA_MAX_SCHEMA_VERSION, currentSchemaVersion()
        )
    }

    @Test
    fun `diagnostic projection excludes identifiers media and financial columns`() {
        val forbidden = setOf("vin", "licensePlate", "photosPaths", "mainPhotoPath", "price",
            "totalCost", "partsCost", "serviceCost", "serviceAddress", "stationName")
        for ((table, projection) in LadogaSnapshot.columns) {
            assertTrue(table, projection.split(',').none { it in forbidden })
        }
        assertEquals(setOf("cars", "breakdowns", "parts", "consumables", "refuelings", "oil_top_ups"),
            LadogaSnapshot.columns.keys)
    }

    // --- сборка снимка ---

    @Test
    fun `work items lose cost but keep name and notes`() {
        val raw = """[{"name":"Замена масла","cost":1500.0,"notes":"5W-40"},{"name":"Развал","cost":0.0}]"""
        val cell = LadogaSnapshot.cell("workItems", raw)
        val work = JsonParser.parseString(cell.asString).asJsonArray
        assertEquals(2, work.size())
        assertTrue(work.none { it.asJsonObject.has("cost") })
        assertEquals("Замена масла", work[0].asJsonObject.get("name").asString)
        assertEquals("5W-40", work[0].asJsonObject.get("notes").asString)
    }

    @Test
    fun `corrupted work items do not break snapshot`() {
        assertTrue(LadogaSnapshot.cell("workItems", "[{не json").isJsonNull)
        assertTrue(LadogaSnapshot.cell("workItems", """{"name":"x"}""").isJsonNull)
        assertEquals("[]", LadogaSnapshot.cell("workItems", "[]").asString)
    }

    @Test
    fun `cost field name only stripped inside workItems column`() {
        // Текстовая колонка с похожим содержимым не трогается
        val notes = """[{"cost":1}]"""
        assertEquals(notes, LadogaSnapshot.cell("notes", notes).asString)
    }

    @Test
    fun `non finite numbers become null so json stays valid`() {
        assertTrue(LadogaSnapshot.cell("liters", Double.NaN).isJsonNull)
        assertTrue(LadogaSnapshot.cell("liters", Double.POSITIVE_INFINITY).isJsonNull)
        assertEquals(42.5, LadogaSnapshot.cell("liters", 42.5).asDouble, 0.0)
        assertEquals(Long.MAX_VALUE, LadogaSnapshot.cell("createdAt", Long.MAX_VALUE).asLong)
        assertTrue(LadogaSnapshot.cell("notes", null).isJsonNull)
    }

    private fun car(createdAt: Long) = JsonArray().apply {
        add(JsonObject().apply {
            addProperty("id", 7L)
            addProperty("createdAt", createdAt)
        })
    }

    @Test
    fun `snapshot has v1 layout and empty tables`() {
        val parts = JsonArray().apply { add(JsonObject().apply { addProperty("id", 1L) }) }
        val json = JsonParser.parseString(
            LadogaSnapshot.build(car(100L), 100L, "2026-12-02T10:00:00Z", mapOf("parts" to parts))
        ).asJsonObject
        assertEquals(1, json.get("version").asInt)
        assertEquals(7L, json.getAsJsonObject("car").get("id").asLong)
        assertEquals("2026-12-02T10:00:00Z", json.get("read_at").asString)
        assertEquals(1, json.getAsJsonArray("parts").size())
        for (table in listOf("breakdowns", "consumables", "refuelings", "oil_top_ups")) {
            assertEquals(table, 0, json.getAsJsonArray(table).size())
        }
        assertFalse(json.has("cars"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `snapshot rejects car recreated under same id`() {
        LadogaSnapshot.build(car(100L), 101L, "now", emptyMap())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `snapshot rejects deleted car`() {
        LadogaSnapshot.build(JsonArray(), 100L, "now", emptyMap())
    }

    // --- сертификат Ладоги ---

    @Test
    fun `digest parsing accepts apksigner and keytool formats`() {
        val hex = "ef044201b3422fa540e94fef5179d1345c3a4888dc2c93ac5590529c59ca140c"
        val colon = hex.uppercase().chunked(2).joinToString(":")
        val parsed = LadogaCaller.parseDigests(" $hex , $colon ,")
        assertEquals(2, parsed.size)
        assertArrayEquals(parsed[0], parsed[1])
        assertEquals(0xef.toByte(), parsed[0][0])
        assertEquals(0x0c.toByte(), parsed[0][31])
        assertTrue(LadogaCaller.parseDigests("").isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `malformed digest is rejected`() {
        LadogaCaller.parseDigests("abc123")
    }

    @Test
    fun `configured Ladoga certificates are valid`() {
        LadogaCaller.parseDigests(BuildConfig.LADOGA_CERT_SHA256)
    }
}
