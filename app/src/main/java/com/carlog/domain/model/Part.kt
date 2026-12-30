package com.carlog.domain.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "parts",
    foreignKeys = [
        ForeignKey(
            entity = Car::class,
            parentColumns = ["id"],
            childColumns = ["carId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["carId"])]
)
data class Part(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val carId: Long,
    val name: String,
    val manufacturer: String? = null,
    val partNumber: String? = null,
    val installDate: Long,
    val installMileage: Int,
    val installationType: String, // "Самостоятельно", "Сервис"
    // Сумма за всю позицию, а не цена штуки: её читают статистика и стоимость события
    val price: Double,
    val servicePrice: Double? = null,
    val serviceName: String? = null,
    val serviceAddress: String? = null,
    val photosPaths: List<String>? = null,
    val isBroken: Boolean = false,
    val breakdownDate: Long? = null,
    val breakdownMileage: Int? = null,
    val mileageDriven: Int? = null,
    val notes: String? = null,
    val maintenanceType: String? = null, // "REPAIR", "SCHEDULED_SERVICE", "MODIFICATION"
    // Показывать ли запись в модуле «Запчасти». Мелочь вроде прокладок можно скрыть:
    // стоимость и привязка к событию сохраняются, из списка запчастей запись пропадает
    val showInPartsList: Boolean = true,
    // Сколько штук в позиции (две шаровые). Цена штуки не хранится — это price / quantity
    val quantity: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) : java.io.Serializable
