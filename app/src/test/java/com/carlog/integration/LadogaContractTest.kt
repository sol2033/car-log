package com.carlog.integration

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LadogaContractTest {
    @Test
    fun `diagnostic projection preserves service links and part failures`() {
        val consumables = LadogaData.columns.getValue("consumables").split(',')
        assertTrue("legacy reverse link", "linkedMaintenanceId" in consumables)
        val parts = LadogaData.columns.getValue("parts").split(',')
        assertTrue(parts.containsAll(listOf("isBroken", "breakdownDate", "breakdownMileage")))
        val events = LadogaData.columns.getValue("breakdowns").split(',')
        assertTrue(events.containsAll(listOf("brokenPartId", "brokenPartName")))
    }

    @Test
    fun `all projected columns exist in current Room schema`() {
        val relative = "schemas/com.carlog.data.local.CarLogDatabase/29.json"
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        val schema = Gson().fromJson(file.readText(), JsonObject::class.java)
        val entities = schema.getAsJsonObject("database").getAsJsonArray("entities")
            .associate { element ->
                val entity = element.asJsonObject
                entity.get("tableName").asString to entity.getAsJsonArray("fields")
                    .map { it.asJsonObject.get("columnName").asString }.toSet()
            }
        for ((table, projection) in LadogaData.columns.toList() + ("cars" to LadogaData.selectionColumns)) {
            val known = requireNotNull(entities[table]) { table }
            for (column in projection.split(',')) assertTrue("$table.$column", column in known)
        }
    }

    @Test
    fun `diagnostic projection excludes identifiers media and financial columns`() {
        val forbidden = setOf("vin", "licensePlate", "photosPaths", "mainPhotoPath", "price",
            "totalCost", "partsCost", "serviceCost", "serviceAddress", "stationName")
        for ((table, projection) in LadogaData.columns) {
            assertTrue(table, projection.split(',').none { it in forbidden })
        }
        assertEquals(setOf("cars", "breakdowns", "parts", "consumables", "refuelings", "oil_top_ups"),
            LadogaData.columns.keys)
    }
}
