package com.carlog.presentation.screens.report

import com.carlog.domain.model.Accident
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.Car
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.Expense
import com.carlog.domain.model.Fine
import com.carlog.domain.model.FineViolationTypes
import com.carlog.domain.model.Part
import com.carlog.domain.model.Refueling
import com.carlog.domain.model.TollPayment
import com.carlog.domain.model.WorkItem
import com.carlog.presentation.screens.statistics.StatisticsSource
import com.carlog.util.DateUtils
import java.time.LocalDate

/** Правдоподобные данные машины на все модули отчёта — для образца и проверок целостности */
internal object ReportFixtures {

    fun sampleSource(today: LocalDate): StatisticsSource {
        fun at(date: LocalDate) = DateUtils.startOfDayMillis(date) + 12 * 3_600_000L
        val car = Car(
            id = 1, brand = "Lada", model = "Vesta", year = 2020, color = "Белый", licensePlate = "А123ВС77",
            vin = "XTAGFK330LY123456", engineModel = "21129", engineVolume = 1.6, transmissionType = "Механика",
            driveType = "Передний", bodyType = "Седан", fuelType = "Бензин", currentMileage = 98_400,
            purchaseMileage = 41_000, purchaseDate = at(LocalDate.of(2023, 3, 10)), mainPhotoPath = null,
            photosPaths = null, notes = null, createdAt = 0, updatedAt = 0
        )
        val parts = listOf(
            Part(id = 10, carId = 1, name = "Шаровая опора", manufacturer = "Lemförder", partNumber = "2190-2904192",
                installDate = at(LocalDate.of(2025, 4, 12)), installMileage = 82_300, installationType = "Сервис",
                price = 3_200.0, maintenanceType = "REPAIR", quantity = 2),
            Part(id = 11, carId = 1, name = "Защита картера", manufacturer = "Шериф", installDate = at(LocalDate.of(2025, 6, 2)),
                installMileage = 86_100, installationType = "Сервис", price = 6_500.0, maintenanceType = "MODIFICATION"),
            Part(id = 12, carId = 1, name = "Бампер передний", installDate = at(LocalDate.of(2024, 11, 20)),
                installMileage = 71_000, installationType = "ДТП", price = 14_000.0),
            Part(id = 13, carId = 1, name = "Аккумулятор", manufacturer = "Varta", installDate = at(LocalDate.of(2024, 1, 15)),
                installMileage = 55_200, installationType = "Самостоятельно", price = 8_900.0, isBroken = true,
                breakdownMileage = 97_000, mileageDriven = 41_800)
        )
        fun consumable(id: Long, category: String, cost: Double, event: Long?, date: LocalDate, mileage: Int, qty: Int = 1, interval: Int? = 15_000) =
            Consumable(id = id, carId = 1, category = category, manufacturer = "Mann", articleNumber = null,
                installationMileage = mileage, installationDate = at(date), linkedMaintenanceId = event,
                replacementMileage = null, replacementDate = null, cost = cost, isInstalledAtService = event != null,
                serviceCost = null, volume = null, replacementIntervalMileage = interval, replacementIntervalDays = 365,
                isActive = true, notes = null, quantity = qty, createdAt = 0, updatedAt = 0)
        val consumables = listOf(
            consumable(20, "Масло в двигателе", 4_200.0, 1, LocalDate.of(2025, 6, 2), 86_100),
            consumable(21, "Фильтр масляный", 650.0, 1, LocalDate.of(2025, 6, 2), 86_100),
            consumable(22, "Свечи зажигания", 2_400.0, 1, LocalDate.of(2025, 6, 2), 86_100, qty = 4, interval = 30_000),
            consumable(23, "Фильтр салонный", 900.0, null, LocalDate.of(2024, 9, 1), 68_000)
        )
        val breakdowns = listOf(
            Breakdown(id = 1, carId = 1, title = "ТО-90 и защита картера", description = "", breakdownDate = at(LocalDate.of(2025, 6, 2)),
                breakdownMileage = 86_100, maintenanceType = "SCHEDULED_SERVICE", installedPartIds = listOf(11),
                linkedConsumableIds = listOf(20, 21, 22), partsCost = 13_750.0, serviceCost = 3_500.0,
                totalCost = 17_250.0, isServiceMaintenance = true, serviceName = "Автосервис «Мотор»",
                workItems = listOf(WorkItem("Замена масла", 1_500.0), WorkItem("Установка защиты", 2_000.0))),
            Breakdown(id = 2, carId = 1, title = "Стук в подвеске", description = "", breakdownDate = at(LocalDate.of(2025, 4, 12)),
                breakdownMileage = 82_300, maintenanceType = "REPAIR", installedPartIds = listOf(10), partsCost = 6_400.0,
                serviceCost = 2_500.0, totalCost = 8_900.0, isServiceMaintenance = true, serviceName = "Автосервис «Мотор»",
                brokenPartName = "Шаровая опора")
        )
        val accidents = listOf(
            Accident(id = 1, carId = 1, date = at(LocalDate.of(2024, 11, 20)), mileage = 71_000, location = "Москва, ул. Ленина",
                damageDescription = "Удар в передний бампер на парковке", severity = "Незначительная", isUserAtFault = false,
                osagoPayout = 12_000.0, kaskoPayout = null, culpritPayout = null, installedPartIds = listOf(12),
                repairCost = 18_500.0, photosPaths = null, documentPath = null, notes = null)
        )
        val refuelings = (0 until 40).map { i ->
            Refueling(id = 100L + i, carId = 1, date = at(today.minusDays(14L * (40 - i))), mileage = 60_000 + i * 960,
                liters = 38.0 + i % 5, fuelType = "АИ-95", pricePerLiter = 52.4 + i * 0.07,
                totalCost = (38.0 + i % 5) * (52.4 + i * 0.07), stationName = if (i % 2 == 0) "Лукойл" else "Газпромнефть")
        }
        val expenses = listOf(
            Expense(id = 1, carId = 1, date = at(LocalDate.of(2025, 5, 1)), mileage = 84_000, category = "Шины", title = "Летняя резина", cost = 32_000.0),
            Expense(id = 2, carId = 1, date = at(LocalDate.of(2025, 7, 12)), mileage = 88_000, category = "Самомойка", cost = 450.0)
        )
        val documents = listOf(
            CarDocument(id = 1, carId = 1, type = "ОСАГО", number = "ХХХ 0123456789", organization = "Ингосстрах",
                startDate = at(LocalDate.of(2026, 3, 10)), expiryDate = at(LocalDate.of(2027, 3, 9)), cost = 9_800.0)
        )
        val fines = listOf(
            Fine(id = 1, carId = 1, date = at(LocalDate.of(2025, 8, 3)), amount = 500.0, violationType = FineViolationTypes.SPEEDING,
                location = "МКАД, 45 км", isPaid = true, paidDate = at(LocalDate.of(2025, 8, 10)), paidAmount = 250.0)
        )
        return StatisticsSource(
            car = car, accidents = accidents, breakdowns = breakdowns, consumables = consumables, parts = parts,
            refuelings = refuelings, expenses = expenses, documents = documents, fines = fines,
            tollPayments = listOf(
                TollPayment(id = 1, carId = 1, date = at(LocalDate.of(2025, 7, 20)), amount = 450.0, roadName = "М-11 «Нева»")
            ), oilTopUps = emptyList(), oilEnabled = true
        )
    }
}
