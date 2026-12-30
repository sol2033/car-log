package com.carlog.presentation.screens.report

import com.carlog.util.StoredValues
import com.carlog.R
import com.carlog.data.preferences.Currency
import com.carlog.domain.model.Accident
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.Car
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.DocumentTypes
import com.carlog.domain.model.Fine
import com.carlog.domain.model.FineViolationTypes
import com.carlog.domain.model.MileageFilter
import com.carlog.domain.model.Part
import com.carlog.domain.model.Refueling
import com.carlog.domain.model.CostDistributionItem
import com.carlog.domain.model.CarStatistics
import com.carlog.domain.model.GeneralStatistics
import com.carlog.domain.model.OilConsumptionSummary
import com.carlog.domain.model.OilVolumeUnit
import com.carlog.presentation.screens.statistics.StatisticsCalculator
import com.carlog.presentation.screens.statistics.StatisticsGrouping
import com.carlog.presentation.screens.statistics.StatisticsSource
import com.carlog.util.DateUtils
import com.carlog.util.formatCurrency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Содержимое отчёта в PDF (1.4.1): какие модули попали в документ, какие записи вошли
 * в журналы по диапазону и с какими итогами. Рисование страниц — на устройстве, здесь его нет.
 */
class ReportComposerTest {

    /** Строка ресурса — её id и аргументы: так видно, какая строка и с чем подставлена */
    private val storedById = StoredValues.labels.entries.associate { (value, id) -> id to value }

    private val strings = ReportStrings { id, args ->
        // Значения из базы (категории, топливо) — их русским текстом: он и есть подпись
        storedById[id] ?: if (args.isEmpty()) "#$id" else "#$id(${args.joinToString("|")})"
    }

    private val today = LocalDate.of(2026, 10, 17)
    private fun at(date: LocalDate) = DateUtils.startOfDayMillis(date) + 12 * 3_600_000L

    private val car = Car(
        id = 1, brand = "Lada", model = "Vesta", year = 2020, color = null, licensePlate = "А123ВС77",
        vin = null, engineModel = null, engineVolume = 1.6, transmissionType = null, driveType = null,
        bodyType = null, fuelType = "Бензин", currentMileage = 100_000, purchaseMileage = 50_000,
        purchaseDate = at(LocalDate.of(2024, 1, 1)), mainPhotoPath = null, photosPaths = null,
        notes = null, createdAt = 0, updatedAt = 0
    )

    private fun event(
        id: Long,
        date: LocalDate,
        mileage: Int,
        partIds: List<Long>? = null,
        partsCost: Double,
        serviceCost: Double? = null,
        type: String? = null,
        title: String = "Событие $id"
    ) = Breakdown(
        id = id, carId = 1, title = title, description = "", breakdownDate = at(date),
        breakdownMileage = mileage, maintenanceType = type, installedPartIds = partIds,
        partsCost = partsCost, serviceCost = serviceCost, totalCost = partsCost + (serviceCost ?: 0.0)
    )

    private fun part(
        id: Long,
        price: Double,
        quantity: Int = 1,
        type: String? = "REPAIR",
        date: LocalDate = LocalDate.of(2025, 5, 1),
        mileage: Int = 80_000,
        visible: Boolean = true,
        installationType: String = "Сервис"
    ) = Part(
        id = id, carId = 1, name = "Деталь $id", installDate = at(date), installMileage = mileage,
        installationType = installationType, price = price, maintenanceType = type,
        showInPartsList = visible, quantity = quantity
    )

    private fun consumable(id: Long, eventId: Long?, cost: Double, quantity: Int = 1) = Consumable(
        id = id, carId = 1, category = "Свечи зажигания", manufacturer = null, articleNumber = null,
        installationMileage = 80_000, installationDate = at(LocalDate.of(2025, 5, 1)),
        linkedMaintenanceId = eventId, replacementMileage = null, replacementDate = null, cost = cost,
        isInstalledAtService = false, serviceCost = null, volume = null,
        replacementIntervalMileage = 30_000, replacementIntervalDays = null, isActive = true,
        notes = null, quantity = quantity, createdAt = 0, updatedAt = 0
    )

    private fun accident(date: LocalDate, mileage: Int, repairCost: Double, kasko: Double? = null) = Accident(
        id = 1, carId = 1, date = at(date), mileage = mileage, location = null, damageDescription = "Бампер",
        severity = "Средняя", isUserAtFault = false, osagoPayout = null, kaskoPayout = kasko,
        culpritPayout = null, installedPartIds = null, repairCost = repairCost, compensationPaid = null,
        photosPaths = null, documentPath = null, notes = null
    )

    private fun source(
        breakdowns: List<Breakdown> = emptyList(),
        parts: List<Part> = emptyList(),
        consumables: List<Consumable> = emptyList(),
        accidents: List<Accident> = emptyList(),
        documents: List<CarDocument> = emptyList(),
        fines: List<Fine> = emptyList(),
        refuelings: List<Refueling> = emptyList()
    ) = StatisticsSource(
        car = car, accidents = accidents, breakdowns = breakdowns, consumables = consumables,
        parts = parts, refuelings = refuelings, expenses = emptyList(), documents = documents,
        fines = fines, tollPayments = emptyList(), oilTopUps = emptyList(), oilEnabled = true
    )

    private fun compose(source: StatisticsSource, options: ReportOptions): ReportDocument {
        val statistics = StatisticsCalculator.calculate(
            source,
            options.range.toStatisticsQuery(today, options.includeAccidentsInStatistics)
        )
        return ReportComposer(strings, Currency.RUB, today).compose(source, statistics, options)
    }

    private fun ReportDocument.sectionTitles() =
        blocks.filterIsInstance<ReportBlock.SectionTitle>().map { it.text }

    /** Таблица, идущая первой после заголовка модуля */
    private fun ReportDocument.tableOf(@Suppress("SameParameterValue") titleRes: Int): ReportBlock.Table? {
        val start = blocks.indexOfFirst { it is ReportBlock.SectionTitle && it.text == "#$titleRes" }
        if (start < 0) return null
        return blocks.drop(start + 1)
            .takeWhile { it !is ReportBlock.SectionTitle }
            .filterIsInstance<ReportBlock.Table>()
            .firstOrNull()
    }

    private fun ReportDocument.notesOf(titleRes: Int): List<String> {
        val start = blocks.indexOfFirst { it is ReportBlock.SectionTitle && it.text == "#$titleRes" }
        return blocks.drop(start + 1)
            .takeWhile { it !is ReportBlock.SectionTitle }
            .filterIsInstance<ReportBlock.Note>()
            .map { it.text }
    }

    private fun money(value: Double) = formatCurrency(value, Currency.RUB)

    /** BUG-135: средний пробег без даты покупки — выдумка, экран статистики его не показывает */
    /** BUG-267: просроченный полис значился «Действует»; у налога хранится дата начисления — он не истекает */
    @Test
    fun `статус документа в отчёте — по сроку`() {
        fun doc(id: Long, type: String, until: LocalDate, active: Boolean = true) = CarDocument(
            id = id, carId = 1, type = type, startDate = at(today.minusYears(1)), expiryDate = at(until), isActive = active
        )
        val report = compose(
            source(
                documents = listOf(
                    doc(1, DocumentTypes.OSAGO, today), doc(2, DocumentTypes.KASKO, today.minusDays(1)),
                    doc(3, DocumentTypes.VEHICLE_TAX, today.minusDays(1)), doc(4, DocumentTypes.OSAGO, today.minusDays(9), active = false)
                )
            ),
            ReportOptions(sections = setOf(ReportSection.LIST_DOCUMENTS))
        )
        assertEquals(
            listOf(
                R.string.report_document_active, R.string.report_document_expired,
                R.string.report_document_active, R.string.report_document_archived
            ).map { "#$it" },
            report.blocks.filterIsInstance<ReportBlock.Table>().single().rows.map { it.last() }
        )
    }

    /** BUG-275: у электромобиля в отчёте был «Пробег на баке» */
    @Test
    fun `запас хода электромобиля в отчёте — на заряде, а не на баке`() {
        fun charge(id: Long, day: Int, mileage: Int) = Refueling(
            id = id, carId = 1, date = at(LocalDate.of(2025, 5, day)), mileage = mileage, liters = 40.0,
            fuelType = "Электричество", totalCost = 400.0, isFullTank = true
        )
        val electric = car.copy(fuelType = "Электро", tankVolume = 60.0)
        val report = compose(
            source(refuelings = listOf(charge(1, 1, 80_000), charge(2, 5, 80_250), charge(3, 9, 80_500))).copy(car = electric),
            ReportOptions(sections = setOf(ReportSection.STATS_FUEL))
        )
        val labels = report.blocks.filterIsInstance<ReportBlock.KeyValues>().flatMap { it.rows }.map { it.first }
        assertTrue("$labels", "#${R.string.fuel_range_battery}" in labels)
        assertFalse("$labels", "#${R.string.report_fuel_range}" in labels)
    }

    @Test
    fun `без даты покупки среднего пробега в отчёте нет`() {
        fun rows(source: StatisticsSource) = compose(source, ReportOptions(sections = setOf(ReportSection.STATS_GENERAL)))
            .blocks.filterIsInstance<ReportBlock.KeyValues>().flatMap { it.rows }.toMap()
        val journal = source(consumables = listOf(consumable(1, null, 500.0)))
        val known = rows(journal)
        val unknown = rows(journal.copy(car = car.copy(purchaseDate = null)))

        assertTrue("#${R.string.report_km_per_month}" in known)
        assertEquals("#${R.string.stats_no_purchase_date}", unknown["#${R.string.report_km_per_day}"])
        assertFalse("#${R.string.report_km_per_month}" in unknown)
        // BUG-290: по одной записи расстояния нет, а стояло «0,00 ₽»
        assertEquals("—", known["#${R.string.report_cost_per_km}"])
        // BUG-276: куплена сегодня — среднего ещё нет, а стояло «0 км»
        val boughtToday = rows(journal.copy(car = car.copy(purchaseDate = System.currentTimeMillis())))
        assertEquals("—", boughtToday["#${R.string.report_km_per_day}"])
    }

    @Test
    fun `в отчёт попадают только выбранные модули и в постоянном порядке`() {
        val doc = compose(
            source(),
            ReportOptions(sections = setOf(ReportSection.LIST_ACCIDENTS, ReportSection.CAR_INFO))
        )
        assertEquals(
            listOf("#${R.string.report_section_car}", "#${R.string.report_section_list_accidents}"),
            doc.sectionTitles()
        )
    }

    @Test
    fun `журнал ремонтов — только ремонт и тюнинг, ТО — только события с расходниками`() {
        val repair = event(1, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(10), partsCost = 3_000.0)
        val service = event(2, LocalDate.of(2025, 6, 1), 85_000, partsCost = 2_000.0)
        val doc = compose(
            source(
                breakdowns = listOf(repair, service),
                parts = listOf(part(10, 3_000.0)),
                consumables = listOf(consumable(20, eventId = 2, cost = 2_000.0))
            ),
            ReportOptions(sections = setOf(ReportSection.LIST_MAINTENANCE, ReportSection.LIST_REPAIRS))
        )

        val maintenance = doc.tableOf(R.string.report_section_list_maintenance)!!
        assertEquals(1, maintenance.rows.size)
        assertTrue(maintenance.rows[0][2].startsWith("Событие 2"))
        assertEquals(money(2_000.0), maintenance.footer!!.last())

        val repairs = doc.tableOf(R.string.report_section_list_repairs)!!
        assertEquals(1, repairs.rows.size)
        assertTrue(repairs.rows[0][3].startsWith("Событие 1"))
        assertEquals(money(3_000.0), repairs.footer!!.last())
    }

    /**
     * Заезд «ТО + ремонт» нельзя разделить по стоимости работ, поэтому он есть в обоих
     * журналах с полной суммой — и об этом сказано один раз, а не под каждым журналом.
     */
    @Test
    fun `комплексный заезд есть в обоих журналах и пояснение одно`() {
        val mixed = event(1, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(10), partsCost = 5_000.0)
        val doc = compose(
            source(
                breakdowns = listOf(mixed),
                parts = listOf(part(10, 3_000.0)),
                consumables = listOf(consumable(20, eventId = 1, cost = 2_000.0))
            ),
            ReportOptions(sections = setOf(ReportSection.LIST_MAINTENANCE, ReportSection.LIST_REPAIRS))
        )
        assertEquals(1, doc.tableOf(R.string.report_section_list_maintenance)!!.rows.size)
        assertEquals(1, doc.tableOf(R.string.report_section_list_repairs)!!.rows.size)
        val mixedNotes = doc.blocks.filterIsInstance<ReportBlock.Note>()
            .count { it.text == "#${R.string.report_note_mixed_events}" }
        assertEquals(1, mixedNotes)
    }

    /** BUG-194: запись без галочки «в сервисе», но с сервисом и его ценой, печаталась «своими силами» */
    @Test
    fun `сервис в журнале виден и без галочки`() {
        val base = event(1, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(10), partsCost = 3_000.0)
        fun row(event: Breakdown) = compose(
            source(breakdowns = listOf(event), parts = listOf(part(10, 3_000.0))),
            ReportOptions(sections = setOf(ReportSection.LIST_REPAIRS))
        ).tableOf(R.string.report_section_list_repairs)!!.rows[0][3].split("\n")

        assertTrue("#${R.string.report_self}" in row(base))
        assertTrue("СТО Мотор" in row(base.copy(serviceName = "СТО Мотор", serviceAddress = "")))
        assertTrue("#${R.string.report_service}" in row(base.copy(serviceCost = 1_000.0, totalCost = 4_000.0)))
        assertTrue("#${R.string.report_service}" in row(base.copy(isServiceMaintenance = true)))
    }

    @Test
    fun `количество видно в позиции события`() {
        val repair = event(1, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(10), partsCost = 3_000.0)
        val doc = compose(
            source(breakdowns = listOf(repair), parts = listOf(part(10, 3_000.0, quantity = 2))),
            ReportOptions(sections = setOf(ReportSection.LIST_REPAIRS))
        )
        val work = doc.tableOf(R.string.report_section_list_repairs)!!.rows[0][3]
        assertTrue(work, work.contains("Деталь 10 ×2 — ${money(3_000.0)}"))
        assertTrue(work, work.contains("#${R.string.report_per_item}(${money(1_500.0)})"))
    }

    @Test
    fun `диапазон дат отбирает записи журнала`() {
        val old = event(1, LocalDate.of(2024, 3, 1), 60_000, partIds = listOf(10), partsCost = 1_000.0)
        val recent = event(2, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(11), partsCost = 2_000.0)
        val doc = compose(
            source(breakdowns = listOf(old, recent), parts = listOf(part(10, 1_000.0), part(11, 2_000.0))),
            ReportOptions(
                sections = setOf(ReportSection.LIST_REPAIRS),
                range = ReportRange.Dates(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31))
            )
        )
        val table = doc.tableOf(R.string.report_section_list_repairs)!!
        assertEquals(1, table.rows.size)
        assertEquals(money(2_000.0), table.footer!!.last())
    }

    @Test
    fun `диапазон пробега отбирает записи журнала`() {
        val low = event(1, LocalDate.of(2024, 3, 1), 60_000, partIds = listOf(10), partsCost = 1_000.0)
        val high = event(2, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(11), partsCost = 2_000.0)
        val doc = compose(
            source(breakdowns = listOf(low, high), parts = listOf(part(10, 1_000.0), part(11, 2_000.0))),
            ReportOptions(sections = setOf(ReportSection.LIST_REPAIRS), range = ReportRange.Mileage(55_000, 70_000))
        )
        val table = doc.tableOf(R.string.report_section_list_repairs)!!
        assertEquals(1, table.rows.size)
        assertTrue(table.rows[0][3].startsWith("Событие 1"))
    }

    /** У документов и штрафов нет пробега: в отчёте по пробегу — пояснение вместо пустой таблицы */
    @Test
    fun `модули без пробега в отчёте по пробегу заменяются пояснением`() {
        val fine = Fine(
            id = 1, carId = 1, date = at(LocalDate.of(2025, 5, 1)), amount = 500.0,
            violationType = FineViolationTypes.SPEEDING, isPaid = true
        )
        val doc = compose(
            source(fines = listOf(fine)),
            ReportOptions(sections = setOf(ReportSection.LIST_FINES_TOLLS), range = ReportRange.Mileage(0, 100_000))
        )
        assertNull(doc.tableOf(R.string.report_section_list_fines))
        assertEquals(listOf("#${R.string.report_note_no_mileage}"), doc.notesOf(R.string.report_section_list_fines))
    }

    /** Итог штрафов — уплаченное: неоплаченное постановление ещё не трата (§4.8) */
    @Test
    fun `итог штрафов считает только оплаченные`() {
        val paid = Fine(
            id = 1, carId = 1, date = at(LocalDate.of(2025, 5, 1)), amount = 1_000.0,
            violationType = FineViolationTypes.SPEEDING, isPaid = true, paidAmount = 500.0
        )
        val unpaid = paid.copy(id = 2, isPaid = false, paidAmount = null)
        val doc = compose(source(fines = listOf(paid, unpaid)), ReportOptions(sections = setOf(ReportSection.LIST_FINES_TOLLS)))
        val table = doc.tableOf(R.string.report_section_list_fines)!!
        assertEquals(2, table.rows.size)
        assertEquals(money(500.0), table.footer!!.last())
    }

    /**
     * ДТП исключены из статистики по умолчанию, но журнал ДТП их показывает:
     * его выбирают ровно затем, чтобы аварии увидеть.
     */
    @Test
    fun `журнал ДТП не зависит от галочки статистики`() {
        val doc = compose(
            source(accidents = listOf(accident(LocalDate.of(2025, 5, 1), 80_000, repairCost = 50_000.0, kasko = 30_000.0))),
            ReportOptions(
                sections = setOf(ReportSection.STATS_GENERAL, ReportSection.LIST_ACCIDENTS),
                includeAccidentsInStatistics = false
            )
        )
        // В статистике аварии нет — данных за период нет вовсе
        assertTrue(doc.notesOf(R.string.report_section_stats_general).contains("#${R.string.report_note_no_data}"))
        val accidents = doc.tableOf(R.string.report_section_list_accidents)!!
        assertEquals(1, accidents.rows.size)
        assertEquals("ремонт минус выплата", money(20_000.0), accidents.footer!!.last())
    }

    @Test
    fun `галочка включает ДТП в общую статистику`() {
        val doc = compose(
            source(accidents = listOf(accident(LocalDate.of(2025, 5, 1), 80_000, repairCost = 50_000.0))),
            ReportOptions(sections = setOf(ReportSection.STATS_GENERAL), includeAccidentsInStatistics = true)
        )
        val values = doc.blocks.filterIsInstance<ReportBlock.KeyValues>().first().rows.toMap()
        assertEquals(money(50_000.0), values["#${R.string.report_total_spent}"])
    }

    @Test
    fun `скрытые из модуля запчасти не попадают в список запчастей`() {
        val doc = compose(
            source(parts = listOf(part(10, 1_000.0), part(11, 50.0, visible = false))),
            ReportOptions(sections = setOf(ReportSection.LIST_PARTS))
        )
        val table = doc.tableOf(R.string.report_section_list_parts)!!
        assertEquals(1, table.rows.size)
        assertEquals(money(1_000.0), table.footer!![4])
    }

    @Test
    fun `пустой журнал — пояснение вместо таблицы`() {
        val doc = compose(source(), ReportOptions(sections = setOf(ReportSection.LIST_MAINTENANCE)))
        assertNull(doc.tableOf(R.string.report_section_list_maintenance))
        assertEquals(listOf("#${R.string.report_note_empty}"), doc.notesOf(R.string.report_section_list_maintenance))
    }

    @Test
    fun `сведения о машине без пустых полей`() {
        val doc = compose(source(), ReportOptions(sections = setOf(ReportSection.CAR_INFO)))
        val rows = doc.blocks.filterIsInstance<ReportBlock.KeyValues>().single().rows.toMap()
        assertEquals("Lada Vesta", rows["#${R.string.report_car_model}"])
        assertEquals("А123ВС77", rows["#${R.string.report_car_plate}"])
        assertFalse("VIN не указан — строки нет", rows.containsKey("#${R.string.report_car_vin}"))
    }

    // region диапазон → запрос статистики

    @Test
    fun `короткий диапазон дат группируется по дням, длинный — по месяцам с годом`() {
        val short = ReportRange.Dates(LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 20))
        assertEquals(StatisticsGrouping.BY_DATE, short.toStatisticsQuery(today, false).grouping)

        val long = ReportRange.Dates(LocalDate.of(2024, 5, 1), LocalDate.of(2025, 5, 20))
        assertEquals(StatisticsGrouping.BY_MONTH_YEAR, long.toStatisticsQuery(today, false).grouping)
    }

    @Test
    fun `диапазон пробега становится фильтром пробега поверх всего времени`() {
        val query = ReportRange.Mileage(10_000, 20_000).toStatisticsQuery(today, includeAccidents = true)
        assertEquals(MileageFilter.CustomRange(10_000, 20_000), query.mileageFilter)
        assertEquals(DateUtils.endOfDayMillis(today), query.endDate)
        assertFalse(query.excludeAccidents)
    }

    /** На многолетнем графике «янв» встретился бы дважды — в подписи есть год */
    @Test
    fun `многолетний график подписан месяцем и годом и сходится с итогом`() {
        val first = event(1, LocalDate.of(2024, 1, 10), 60_000, partsCost = 1_000.0, type = "REPAIR")
        val second = event(2, LocalDate.of(2025, 1, 10), 70_000, partsCost = 2_000.0, type = "REPAIR")
        val range = ReportRange.Dates(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 31))
        val statistics = StatisticsCalculator.calculate(
            source(breakdowns = listOf(first, second)),
            range.toStatisticsQuery(today, false)
        )
        val trend = statistics.general!!.costTrend
        assertEquals(13, trend.size)
        assertEquals(trend.size, trend.map { it.label }.toSet().size)
        assertEquals(statistics.general!!.totalCost, trend.sumOf { it.amount }, 0.01)
    }

    // endregion

    // region правила формы

    @Test
    fun `диапазон формы — начало позже конца недопустимо`() {
        val day = LocalDate.of(2025, 5, 1)
        assertNull(ReportFormRules.range(ReportRangeMode.DATES, day, day.minusDays(1), "", ""))
        assertEquals(ReportRange.Dates(day, day), ReportFormRules.range(ReportRangeMode.DATES, day, day, "", ""))
        assertNull(ReportFormRules.range(ReportRangeMode.MILEAGE, day, day, "90 000", "80 000"))
        assertNull(ReportFormRules.range(ReportRangeMode.MILEAGE, day, day, "", "80 000"))
        assertEquals(
            ReportRange.Mileage(80_000, 90_000),
            ReportFormRules.range(ReportRangeMode.MILEAGE, day, day, "80 000", "90000")
        )
        assertEquals(ReportRange.AllTime, ReportFormRules.range(ReportRangeMode.ALL_TIME, day, day.minusDays(5), "", ""))
    }

    @Test
    fun `имя файла без символов, ломающих сохранение`() {
        assertEquals("CarLog_Lada_Vesta_2026-10-17.pdf", ReportFormRules.fileName(car, today))
        assertEquals(
            "CarLog_BMW_3_E46_2026-10-17.pdf",
            ReportFormRules.fileName(car.copy(brand = "BMW", model = "3/E46:"), today)
        )
        assertEquals("CarLog_2026-10-17.pdf", ReportFormRules.fileName(null, today))
    }

    // endregion

    // region исправления после ревью

    /** Компенсация сложена с ремонтом в колонке затрат — строка в описании объясняет итог */
    @Test
    fun `компенсация пострадавшему видна в описании ДТП`() {
        val atFault = accident(LocalDate.of(2025, 5, 1), 80_000, repairCost = 10_000.0)
            .copy(isUserAtFault = true, compensationPaid = 30_000.0)
        val doc = compose(source(accidents = listOf(atFault)), ReportOptions(sections = setOf(ReportSection.LIST_ACCIDENTS)))
        val row = doc.tableOf(R.string.report_section_list_accidents)!!.rows.single()
        assertTrue(row[2], row[2].contains("#${R.string.report_compensation}(${money(30_000.0)})"))
        assertEquals(money(40_000.0), row[3])
        assertEquals(money(40_000.0), row[5])
    }

    /** Перерасход ресурса — «просрочено на 500 км», а не «-500 км» */
    @Test
    fun `перерасход ресурса расходника подписан словами`() {
        val worn = consumable(20, eventId = null, cost = 500.0).copy(
            installationMileage = 60_000,
            replacementIntervalMileage = 39_500
        )
        val doc = compose(source(consumables = listOf(worn)), ReportOptions(sections = setOf(ReportSection.LIST_CONSUMABLES)))
        val remaining = doc.tableOf(R.string.report_section_list_consumables)!!.rows.single()[3]
        assertEquals("#${R.string.report_overdue}(#${R.string.report_km_value}(500))", remaining)
    }

    /** BUG-248: шины, переехавшие из расходников в «Колёса», пропадали из таблицы */
    @Test
    fun `шины на машине есть в текущих расходниках`() {
        val item = com.carlog.presentation.screens.statistics.StatsFixtures.wheel(3, today, 1.0)
            .copy(manufacturer = "Nokian", replacementIntervalMileage = 40_000)
        val usage = com.carlog.domain.model.WheelUsage(1, 1, 3, fromDate = item.purchaseDate, fromMileage = car.currentMileage - 1_000)
        val set = com.carlog.domain.model.WheelSet(1, 1, com.carlog.domain.model.WheelSeason.SUMMER, createdAt = 0, updatedAt = 0)
        val doc = compose(
            source().copy(wheels = com.carlog.domain.model.WheelData(listOf(set), listOf(item), listOf(usage))),
            ReportOptions(sections = setOf(ReportSection.LIST_CONSUMABLES))
        )
        val row = doc.tableOf(R.string.report_section_list_consumables)!!.rows.single()
        assertTrue(row[0], row[0].endsWith("Nokian"))
        assertTrue(row[3], row[3].contains("39") && row[3].contains("000"))
    }

    /** Цветов десять: одиннадцатая доля повторила бы цвет первой, поэтому хвост — «Прочее» */
    @Test
    fun `круговая больше десяти долей сворачивает хвост`() {
        val items = (1..12).map { CostDistributionItem("Категория $it", amount = 100.0 * it, percentage = 0f) }
        val statistics = CarStatistics(
            general = GeneralStatistics(
                totalCost = items.sumOf { it.amount }, costPerKm = 0.0, averageKmPerDay = 0.0,
                averageKmPerMonth = 0.0, mostExpensiveMonth = null, costDistribution = items,
                costTrend = emptyList()
            ),
            fuel = null, repairs = null, expenses = null, consumables = null
        )
        val doc = ReportComposer(strings, Currency.RUB, today)
            .compose(source(), statistics, ReportOptions(sections = setOf(ReportSection.STATS_GENERAL)))
        val pie = doc.blocks.filterIsInstance<ReportBlock.Pie>().single()
        assertEquals(10, pie.slices.size)
        assertEquals("Категория 12", pie.slices.first().label)
        assertEquals("#${R.string.report_other}", pie.slices.last().label)
        assertEquals("сумма не теряется", items.sumOf { it.amount }, pie.slices.sumOf { it.value }, 0.01)
        assertEquals(100.0 + 200.0 + 300.0, pie.slices.last().value, 0.01)
    }

    @Test
    fun `цена литра в журнале заправок до копеек`() {
        val refueling = Refueling(
            id = 1, carId = 1, date = at(LocalDate.of(2025, 5, 1)), mileage = 80_000, liters = 40.0,
            fuelType = "АИ-95", pricePerLiter = 54.99, totalCost = 2_199.6
        )
        val doc = compose(source(refuelings = listOf(refueling)), ReportOptions(sections = setOf(ReportSection.LIST_REFUELINGS)))
        assertEquals(money(54.99), doc.tableOf(R.string.report_section_list_refuelings)!!.rows.single()[4])
    }

    /**
     * Расход масла в отчёте — в единице из настроек. Заодно регрессия: раньше шёл через
     * formatNumber с одним знаком, и 0,25 л/1000 км печаталось как «0,3».
     */
    @Test
    fun `расход масла в отчёте — в единице из настроек и без округления до десятых`() {
        val statistics = CarStatistics(
            general = null, fuel = null, repairs = null, expenses = null, consumables = null,
            oil = OilConsumptionSummary(
                intervals = emptyList(), overallPer1000Km = 0.25, overallIsApproximate = false,
                overallUsesGuessedDipstick = false, unassignedTopUps = emptyList(), current = null
            )
        )
        val options = ReportOptions(sections = setOf(ReportSection.STATS_CONSUMABLES))
        fun overall(unit: OilVolumeUnit) = ReportComposer(strings, Currency.RUB, today, unit)
            .compose(source(), statistics, options)
            .blocks.filterIsInstance<ReportBlock.KeyValues>().first().rows.first().second

        assertEquals("#${R.string.report_per_1000_km}(250|#${R.string.oil_unit_ml})", overall(OilVolumeUnit.MILLILITERS))
        assertEquals(
            "#${R.string.report_per_1000_km}(${java.text.DecimalFormat("0.00").format(0.25)}|#${R.string.oil_unit_l})",
            overall(OilVolumeUnit.LITERS)
        )
    }

    // endregion

    /** BUG-023: полис, который ещё не начался, был в журнале «за всё время», но не в сумме */
    @Test
    fun `журнал и статистика отрезают будущее по одной границе`() {
        fun at(day: LocalDate) = DateUtils.startOfDayMillis(day) + 1
        for (range in listOf(ReportRange.AllTime, ReportRange.Mileage(0, 100_000), ReportRange.Dates(today, today.plusDays(30)))) {
            val query = range.toStatisticsQuery(today, false)
            for (day in listOf(today.minusDays(1), today, today.plusDays(1), today.plusDays(30), today.plusDays(31))) {
                assertEquals("$range $day", at(day) in query.startDate..query.endDate, range.contains(at(day), 50_000, today))
            }
        }
    }

    /** BUG-107 */
    @Test
    fun `литры заправки не округляются до десятых`() {
        val refueling = Refueling(id = 1, carId = 1, date = at(LocalDate.of(2025, 5, 1)), mileage = 80_000,
            liters = 41.325, fuelType = "АИ-95", totalCost = 2_000.0)
        val table = compose(source(refuelings = listOf(refueling)), ReportOptions(sections = setOf(ReportSection.LIST_REFUELINGS)))
            .tableOf(R.string.report_section_list_refuelings)!!
        assertTrue("${table.rows[0]}", table.rows[0].any { it.contains(com.carlog.util.formatVolume(41.325)) })
    }

    /** BUG-107: старые записи */
    @Test
    fun `запчасть с типом ТО видна в журнале ТО`() {
        val service = event(1, LocalDate.of(2025, 5, 1), 80_000, partIds = listOf(10, 11), partsCost = 3_500.0)
        val parts = listOf(part(10, 3_000.0, type = "SCHEDULED_SERVICE"), part(11, 500.0))
        val table = compose(source(breakdowns = listOf(service), parts = parts),
            ReportOptions(sections = setOf(ReportSection.LIST_MAINTENANCE))).tableOf(R.string.report_section_list_maintenance)!!
        assertTrue(table.rows[0][2].contains("Деталь 10"))
        assertFalse("ремонтная — в журнале ремонтов", table.rows[0][2].contains("Деталь 11"))
    }
}
