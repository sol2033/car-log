package com.carlog.domain.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Сезон комплекта. Запаска — не сезон: она стоит отдельно и пробега не набирает.
 * [UNKNOWN] — шины перенесены из старых расходников, где сезона не было: его надо выбрать.
 */
enum class WheelSeason {
    SUMMER, WINTER, ALL_SEASON, SPARE, UNKNOWN;

    companion object {
        /** Что можно выбрать у обычного комплекта */
        val CHOICES = listOf(SUMMER, WINTER, ALL_SEASON)
    }
}

enum class WheelKind { TIRE, DISC }

enum class WheelPosition { FRONT_LEFT, FRONT_RIGHT, REAR_LEFT, REAR_RIGHT }

enum class DiscType { ALLOY, STEEL, FORGED, SPLIT, OTHER }

/** Маркировка усиления. C — «коммерческие», для лёгких грузовиков; LT — то же у американских */
enum class TireMarking { XL, C, LT }

/**
 * Комплект колёс: сезон и название. Сами шины и диски — отдельные [WheelItem]: диски
 * переживают несколько комплектов резины и переходят от одного сезона к другому.
 *
 * @property archivedDate комплект убран в историю (продан, выброшен); null — в ходу
 */
@Entity(
    tableName = "wheel_sets",
    foreignKeys = [
        ForeignKey(entity = Car::class, parentColumns = ["id"], childColumns = ["carId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["carId"])]
)
data class WheelSet(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val carId: Long,
    val season: WheelSeason,
    val name: String? = null,
    val notes: String? = null,
    val archivedDate: Long? = null,
    val createdAt: Long,
    val updatedAt: Long
) : java.io.Serializable

/**
 * Шины или диски: либо сразу весь комплект ([position] null), либо одно колесо, если колёса разные.
 *
 * Пробег не хранится: его считает [WheelRules.itemKm] по отрезкам [WheelUsage].
 *
 * @property setId комплект, в котором стоит; null — лежит в запасе
 * @property cost сумма за все [quantity] штук — в статистику идёт один раз, при покупке
 * @property initialKm сколько уже проехали до того, как попали в журнал
 * @property sourceConsumableId старый расходник «Шины», из которого запись появилась: цена осталась
 * в нём, поэтому [cost] здесь пуст и дважды она не считается
 * @property retiredDate убраны в историю; null — в ходу или в запасе
 */
@Entity(
    tableName = "wheel_items",
    foreignKeys = [
        ForeignKey(entity = Car::class, parentColumns = ["id"], childColumns = ["carId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["carId"])]
)
data class WheelItem(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val carId: Long,
    val setId: Long?,
    val kind: WheelKind,
    val position: WheelPosition? = null,
    val quantity: Int,
    val manufacturer: String? = null,
    val model: String? = null,
    // Шины
    val size: String? = null, // 225x75 R16 или 31x10.5 R15, см. TireSize
    val loadIndex: String? = null, // 102 или 102/100
    val speedIndex: String? = null, // T, H, V…
    val marking: TireMarking? = null,
    // Диски; параметры — как на диске, текстом: они только показываются
    val discType: DiscType? = null,
    val diameter: String? = null,
    val width: String? = null,
    val offset: String? = null, // ET
    val boltPattern: String? = null, // PCD
    val centerBore: String? = null, // DIA
    val initialKm: Int = 0,
    val purchaseDate: Long,
    val purchaseMileage: Int,
    val cost: Double? = null,
    val replacementIntervalMileage: Int? = null,
    val replacementIntervalDays: Int? = null,
    val retiredDate: Long? = null,
    val retiredMileage: Int? = null,
    val sourceConsumableId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long
) : java.io.Serializable

/** Отрезок, когда шина или диск стояли на машине; [toMileage] null — стоят сейчас */
@Entity(
    tableName = "wheel_usages",
    foreignKeys = [
        ForeignKey(entity = Car::class, parentColumns = ["id"], childColumns = ["carId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = WheelItem::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["carId"]), Index(value = ["itemId"])]
)
data class WheelUsage(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val carId: Long,
    val itemId: Long,
    val fromDate: Long,
    val fromMileage: Int,
    val toDate: Long? = null,
    val toMileage: Int? = null
) : java.io.Serializable

/** Замер остатка протектора, мм */
@Entity(
    tableName = "tread_measurements",
    foreignKeys = [
        ForeignKey(entity = Car::class, parentColumns = ["id"], childColumns = ["carId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = WheelItem::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["carId"]), Index(value = ["itemId"])]
)
data class TreadMeasurement(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val carId: Long,
    val itemId: Long,
    val date: Long,
    val mileage: Int,
    val depthMm: Double
) : java.io.Serializable

/** Всё о колёсах одной машины */
data class WheelData(
    val sets: List<WheelSet> = emptyList(),
    val items: List<WheelItem> = emptyList(),
    val usages: List<WheelUsage> = emptyList(),
    val treads: List<TreadMeasurement> = emptyList()
)
