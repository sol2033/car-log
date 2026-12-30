package com.carlog.data.local

import androidx.room.migration.Migration
import com.carlog.data.local.repair.EventPartLinkRepair
import com.carlog.data.local.repair.RepairEvent
import com.carlog.data.local.repair.RepairPart
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Создаем таблицу refuelings
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS refuelings (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                carId INTEGER NOT NULL,
                date INTEGER NOT NULL,
                mileage INTEGER NOT NULL,
                liters REAL NOT NULL,
                fuelType TEXT NOT NULL,
                pricePerLiter REAL,
                totalCost REAL,
                isFullTank INTEGER NOT NULL,
                stationName TEXT,
                fuelConsumption REAL,
                notes TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                FOREIGN KEY(carId) REFERENCES cars(id) ON DELETE CASCADE
            )
        """.trimIndent())
        
        // Создаем индекс для carId
        db.execSQL("CREATE INDEX IF NOT EXISTS index_refuelings_carId ON refuelings(carId)")
        
        // Добавляем новые поля в таблицу cars
        db.execSQL("ALTER TABLE cars ADD COLUMN hasGasEquipment INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE cars ADD COLUMN gasType TEXT DEFAULT NULL")
    }
}
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Добавляем поле serviceCost в таблицу consumables
        db.execSQL("ALTER TABLE consumables ADD COLUMN serviceCost REAL DEFAULT NULL")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Создаем таблицу expenses (прочие расходы)
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                carId INTEGER NOT NULL,
                date INTEGER NOT NULL,
                mileage INTEGER NOT NULL,
                category TEXT NOT NULL,
                cost REAL NOT NULL,
                serviceName TEXT,
                serviceAddress TEXT,
                notes TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL,
                FOREIGN KEY(carId) REFERENCES cars(id) ON DELETE CASCADE
            )
        """.trimIndent())
        
        // Создаем индекс для carId
        db.execSQL("CREATE INDEX IF NOT EXISTS index_expenses_carId ON expenses(carId)")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Создаем индекс для carId в таблице accidents (если еще не существует)
        db.execSQL("CREATE INDEX IF NOT EXISTS index_accidents_carId ON accidents(carId)")
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Добавляем поле title в таблицу expenses
        db.execSQL("ALTER TABLE expenses ADD COLUMN title TEXT DEFAULT NULL")
    }
}

/**
 * Привязывает к старым поломкам их запчасти. Раньше хватало совпадения даты и пробега — и к событию
 * могла прирасти запчасть другой машины или купленная отдельно, а деньги за неё пропадали из
 * расходов. Теперь те же условия, что у [MIGRATION_19_20] ([EventPartLinkRepair]): своя машина,
 * запчасть создана событием, событие на эту дату и пробег одно, сумма сходится со стоимостью.
 * Типа обслуживания в этой версии базы ещё нет.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val type = "REPAIR"
        val claimed = mutableSetOf<Long>()
        val events = db.query(
            "SELECT id, carId, breakdownDate, breakdownMileage, partsCost, installedPartIds FROM breakdowns"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val linked = Regex("\\d+").findAll(cursor.getString(5).orEmpty()).map { it.value.toLong() }.toList()
                    claimed += linked
                    add(
                        RepairEvent(
                            id = cursor.getLong(0),
                            carId = cursor.getLong(1),
                            date = cursor.getLong(2),
                            mileage = cursor.getInt(3),
                            maintenanceType = type,
                            partsCost = cursor.getDouble(4),
                            alreadyLinked = linked.isNotEmpty()
                        )
                    )
                }
            }
        }
        val parts = db.query(
            "SELECT id, carId, installDate, installMileage, installationType, price FROM parts"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    RepairPart(
                        id = cursor.getLong(0),
                        carId = cursor.getLong(1),
                        installDate = cursor.getLong(2),
                        installMileage = cursor.getInt(3),
                        installationType = cursor.getString(4),
                        maintenanceType = type,
                        price = cursor.getDouble(5),
                        claimed = cursor.getLong(0) in claimed
                    )
                )
            }
        }
        EventPartLinkRepair.resolveBreakdownLinks(events, parts).forEach { (breakdownId, partIds) ->
            db.execSQL(
                "UPDATE breakdowns SET installedPartIds = ? WHERE id = ?",
                arrayOf<Any>(partIds.joinToString(",", "[", "]"), breakdownId)
            )
        }
    }
}

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Проверяем, существует ли уже колонка purchaseDate
        val cursor = db.query("PRAGMA table_info(cars)")
        var columnExists = false
        while (cursor.moveToNext()) {
            val columnName = cursor.getString(cursor.getColumnIndex("name"))
            if (columnName == "purchaseDate") {
                columnExists = true
                break
            }
        }
        cursor.close()
        
        // Добавляем поле purchaseDate только если его еще нет
        if (!columnExists) {
            db.execSQL("ALTER TABLE cars ADD COLUMN purchaseDate INTEGER DEFAULT NULL")
        }
    }
}

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Добавляем новые поля в таблицу breakdowns для типов обслуживания
        db.execSQL("ALTER TABLE breakdowns ADD COLUMN maintenanceType TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE breakdowns ADD COLUMN linkedConsumableIds TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE breakdowns ADD COLUMN isServiceMaintenance INTEGER NOT NULL DEFAULT 0")
        
        // Добавляем новое поле в таблицу consumables для связи с ТО
        db.execSQL("ALTER TABLE consumables ADD COLUMN linkedMaintenanceId INTEGER DEFAULT NULL")
    }
}

val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Устанавливаем тип "REPAIR" для всех старых записей без типа
        db.execSQL("UPDATE breakdowns SET maintenanceType = 'REPAIR' WHERE maintenanceType IS NULL")
    }
}

val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Добавляем поле maintenanceType в таблицу parts
        db.execSQL("ALTER TABLE parts ADD COLUMN maintenanceType TEXT DEFAULT NULL")
        
        // Устанавливаем тип "REPAIR" для всех существующих запчастей,
        // которые были добавлены, когда все поломки были по умолчанию ремонтами
        // (запчасти, добавленные напрямую через форму, останутся с NULL - это правильно)
        db.execSQL("""
            UPDATE parts
            SET maintenanceType = 'REPAIR'
            WHERE installationType = 'Сервис'
        """)
    }
}

val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Добавляем в таблицу consumables ForeignKey(carId -> cars.id, ON DELETE CASCADE) и индекс по carId.
        // SQLite не умеет добавлять внешний ключ через ALTER TABLE, поэтому пересоздаём таблицу:
        // создаём новую с нужной схемой, копируем данные, удаляем старую, переименовываем.
        // Схема new-таблицы дословно совпадает с тем, что генерирует Room для @Entity Consumable (v18),
        // иначе Room упадёт при старте на проверке схемы.

        // Откладываем проверку внешних ключей до конца транзакции (как делают авто-миграции Room).
        db.execSQL("PRAGMA defer_foreign_keys = TRUE")

        // 1. Новая таблица с FK
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `consumables_new` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, " +
                "`category` TEXT NOT NULL, " +
                "`manufacturer` TEXT, " +
                "`articleNumber` TEXT, " +
                "`installationMileage` INTEGER NOT NULL, " +
                "`installationDate` INTEGER NOT NULL, " +
                "`linkedMaintenanceId` INTEGER, " +
                "`replacementMileage` INTEGER, " +
                "`replacementDate` INTEGER, " +
                "`cost` REAL, " +
                "`isInstalledAtService` INTEGER NOT NULL, " +
                "`serviceCost` REAL, " +
                "`volume` REAL, " +
                "`replacementIntervalMileage` INTEGER, " +
                "`replacementIntervalDays` INTEGER, " +
                "`isActive` INTEGER NOT NULL, " +
                "`notes` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )

        // 2. Копируем только расходники, у которых машина ещё существует
        //    (заодно чистим возможных "сирот" от удалённых ранее машин и не нарушаем новый FK).
        db.execSQL(
            "INSERT INTO `consumables_new` (" +
                "id, carId, category, manufacturer, articleNumber, installationMileage, installationDate, " +
                "linkedMaintenanceId, replacementMileage, replacementDate, cost, isInstalledAtService, " +
                "serviceCost, volume, replacementIntervalMileage, replacementIntervalDays, isActive, notes, " +
                "createdAt, updatedAt) " +
                "SELECT id, carId, category, manufacturer, articleNumber, installationMileage, installationDate, " +
                "linkedMaintenanceId, replacementMileage, replacementDate, cost, isInstalledAtService, " +
                "serviceCost, volume, replacementIntervalMileage, replacementIntervalDays, isActive, notes, " +
                "createdAt, updatedAt " +
                "FROM `consumables` WHERE carId IN (SELECT id FROM cars)"
        )

        // 3. Удаляем старую таблицу и переименовываем новую
        db.execSQL("DROP TABLE `consumables`")
        db.execSQL("ALTER TABLE `consumables_new` RENAME TO `consumables`")

        // 4. Индекс по carId (имя должно совпадать с ожидаемым Room)
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_consumables_carId` ON `consumables` (`carId`)")
    }
}


val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Создаём таблицу документов автомобиля (страховки, налог и т.п.).
        // Схема дословно совпадает с тем, что генерирует Room для @Entity CarDocument.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `documents` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, " +
                "`type` TEXT NOT NULL, " +
                "`customName` TEXT, " +
                "`number` TEXT, " +
                "`organization` TEXT, " +
                "`startDate` INTEGER, " +
                "`expiryDate` INTEGER NOT NULL, " +
                "`cost` REAL, " +
                "`photoPath` TEXT, " +
                "`notes` TEXT, " +
                "`isActive` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_documents_carId` ON `documents` (`carId`)")
    }
}

/**
 * Ремонт связей «ТО ↔ расходники», порванных прежним багом: формы редактирования собирали
 * запись заново и обнуляли поля, которых нет в форме. Из-за этого:
 * - редактирование ТО стирало `breakdowns.linkedConsumableIds` — удаление ТО переставало
 *   удалять его расходники;
 * - редактирование расходника стирало `consumables.linkedMaintenanceId` — его стоимость
 *   начинала считаться в статистике и внутри ТО, и как «отдельная».
 *
 * Обе стороны связи дублируют друг друга, поэтому уцелевшая половина позволяет восстановить
 * потерянную **точно**, без догадок. Что восстановить нельзя (статус поломки запчасти,
 * стоимость работ по ДТП, createdAt) — здесь не трогаем.
 *
 * Списки id хранятся как JSON-массив Gson (`[1,2,3]`), отсюда сборка строки вручную.
 */
/** Разбор JSON-массива id (`[1,2,3]`), как его пишет Gson-конвертер */
private fun parseIdList(json: String?): List<Long> =
    json?.trim()
        ?.removePrefix("[")?.removeSuffix("]")
        ?.split(",")
        ?.mapNotNull { it.trim().toLongOrNull() }
        ?: emptyList()

/**
 * Восстановление связи «событие → его запчасти», потерянной при редактировании
 * (`installedPartIds` обнулялся). Чиним **только однозначные** случаи, иначе не трогаем:
 *
 * - запчасть создавалась событием, поэтому её `installationType` = «Сервис» (обслуживание)
 *   или «ДТП», а `installDate`/`installMileage` скопированы из события **точно**;
 * - на один такой набор признаков должно приходиться ровно одно событие — иначе непонятно,
 *   к какому из них привязывать;
 * - запчасти, уже привязанные к другому событию, кандидатами не считаются;
 * - для обслуживания дополнительно требуется **точное совпадение суммы**: `partsCost`
 *   считался как сумма цен своих запчастей и при поломке связи уцелел. Если в набор попадёт
 *   посторонняя запчасть — сумма не сойдётся, и случай будет пропущен.
 *
 * У ДТП проверки суммы нет: `repairCost` тем же багом обнулялся. Зато `installationType`
 * = «ДТП» ставится только запчастям, созданным аварией, — принадлежность событию известна,
 * неоднозначным может быть лишь выбор между двумя авариями в один день и пробег, а такие
 * пропускаются.
 *
 * Остальное разбирает экран «Проверка данных» — с показом кандидатов и решением пользователя.
 */
private fun repairEventPartLinks(db: SupportSQLiteDatabase) {
    // Запчасти, уже закреплённые за каким-либо событием
    val claimed = HashSet<Long>()
    db.query("SELECT installedPartIds FROM breakdowns WHERE installedPartIds IS NOT NULL").use { c ->
        while (c.moveToNext()) claimed.addAll(parseIdList(c.getString(0)))
    }
    db.query("SELECT installedPartIds FROM accidents WHERE installedPartIds IS NOT NULL").use { c ->
        while (c.moveToNext()) claimed.addAll(parseIdList(c.getString(0)))
    }

    val parts = mutableListOf<RepairPart>()
    db.query(
        "SELECT id, carId, installDate, installMileage, installationType, price, maintenanceType FROM parts"
    ).use { c ->
        while (c.moveToNext()) {
            val id = c.getLong(0)
            parts.add(
                RepairPart(
                    id = id,
                    carId = c.getLong(1),
                    installDate = c.getLong(2),
                    installMileage = c.getInt(3),
                    installationType = c.getString(4),
                    maintenanceType = if (c.isNull(6)) null else c.getString(6),
                    price = c.getDouble(5),
                    claimed = claimed.contains(id)
                )
            )
        }
    }

    val breakdowns = mutableListOf<RepairEvent>()
    db.query(
        "SELECT id, carId, breakdownDate, breakdownMileage, partsCost, installedPartIds, maintenanceType FROM breakdowns"
    ).use { c ->
        while (c.moveToNext()) {
            breakdowns.add(
                RepairEvent(
                    id = c.getLong(0),
                    carId = c.getLong(1),
                    date = c.getLong(2),
                    mileage = c.getInt(3),
                    maintenanceType = if (c.isNull(6)) null else c.getString(6),
                    partsCost = c.getDouble(4),
                    alreadyLinked = !c.isNull(5)
                )
            )
        }
    }

    val accidents = mutableListOf<RepairEvent>()
    db.query("SELECT id, carId, date, mileage, installedPartIds FROM accidents").use { c ->
        while (c.moveToNext()) {
            accidents.add(
                RepairEvent(
                    id = c.getLong(0),
                    carId = c.getLong(1),
                    date = c.getLong(2),
                    mileage = c.getInt(3),
                    alreadyLinked = !c.isNull(4)
                )
            )
        }
    }

    // Правила сопоставления и их тесты — в EventPartLinkRepair
    val breakdownLinks = EventPartLinkRepair.resolveBreakdownLinks(breakdowns, parts)
    breakdownLinks.forEach { (breakdownId, partIds) ->
        db.execSQL(
            "UPDATE breakdowns SET installedPartIds = '${partIds.joinToString(",", "[", "]")}' " +
                "WHERE id = $breakdownId"
        )
    }

    // Запчасти, только что привязанные к обслуживаниям, для ДТП уже заняты
    val linkedToBreakdowns = breakdownLinks.values.flatten().toSet()
    val partsAfterBreakdowns = parts.map {
        if (linkedToBreakdowns.contains(it.id)) it.copy(claimed = true) else it
    }

    EventPartLinkRepair.resolveAccidentLinks(accidents, partsAfterBreakdowns).forEach { (accidentId, partIds) ->
        db.execSQL(
            "UPDATE accidents SET installedPartIds = '${partIds.joinToString(",", "[", "]")}' " +
                "WHERE id = $accidentId"
        )
    }
}

val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        repairEventPartLinks(db)

        // 1. Расходник знает своё ТО, а ТО его потеряло — восстанавливаем список у ТО
        db.execSQL(
            "UPDATE breakdowns SET linkedConsumableIds = (" +
                "SELECT '[' || group_concat(c.id) || ']' FROM consumables c " +
                "WHERE c.linkedMaintenanceId = breakdowns.id" +
                ") WHERE linkedConsumableIds IS NULL AND EXISTS (" +
                "SELECT 1 FROM consumables c WHERE c.linkedMaintenanceId = breakdowns.id)"
        )

        // 2. Расходник ссылается на несуществующее ТО: так бывало, если ТО сначала
        // отредактировали (связь у него обнулялась), а потом удалили — каскад не сработал,
        // расходник остался «привязанным» к пропавшей записи и выпадал из статистики
        // (не отдельный и ни в одном ТО). Ссылку снимаем — расходник становится отдельным
        db.execSQL(
            "UPDATE consumables SET linkedMaintenanceId = NULL " +
                "WHERE linkedMaintenanceId IS NOT NULL " +
                "AND linkedMaintenanceId NOT IN (SELECT id FROM breakdowns)"
        )

        // 3. Обратный случай: ТО помнит расходник, а расходник потерял ссылку на ТО.
        // Сравниваем по подстроке ,id, — id уникальны, поэтому совпадение однозначно
        db.execSQL(
            "UPDATE consumables SET linkedMaintenanceId = (" +
                "SELECT b.id FROM breakdowns b WHERE b.linkedConsumableIds IS NOT NULL " +
                "AND (',' || replace(replace(b.linkedConsumableIds, '[', ''), ']', '') || ',') " +
                "LIKE ('%,' || consumables.id || ',%') LIMIT 1" +
                ") WHERE linkedMaintenanceId IS NULL AND EXISTS (" +
                "SELECT 1 FROM breakdowns b WHERE b.linkedConsumableIds IS NOT NULL " +
                "AND (',' || replace(replace(b.linkedConsumableIds, '[', ''), ']', '') || ',') " +
                "LIKE ('%,' || consumables.id || ',%'))"
        )
    }
}

/**
 * Новый отсчёт среднего расхода топлива: пропущенная заправка навсегда сбивала среднее,
 * теперь пользователь может назначить новую точку отсчёта (§4.5 бизнес-логики).
 *
 * `refuelings.isConsumptionResetPoint` — заправка, с которой расход считается заново;
 * `cars.fuelResetPending` — запрос пользователя: точкой отсчёта станет следующая заправка.
 */
val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE refuelings ADD COLUMN isConsumptionResetPoint INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL(
            "ALTER TABLE cars ADD COLUMN fuelResetPending INTEGER NOT NULL DEFAULT 0"
        )
    }
}

/**
 * Расходники «Другое» в ТО, список работ с ценами и скрытие мелочи из модуля «Запчасти».
 *
 * `consumables.customName` — название позиции категории «Другое»;
 * `breakdowns.workItems` — JSON-список работ (сумма их стоимостей лежит в `serviceCost`);
 * `parts.showInPartsList` — показывать ли запчасть в модуле «Запчасти» (по умолчанию да,
 * поведение существующих записей не меняется).
 */
val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE consumables ADD COLUMN customName TEXT")
        db.execSQL("ALTER TABLE breakdowns ADD COLUMN workItems TEXT")
        db.execSQL("ALTER TABLE parts ADD COLUMN showInPartsList INTEGER NOT NULL DEFAULT 1")
    }
}

/**
 * Модуль «Штрафы»: отдельный журнал постановлений со статусом оплаты.
 *
 * Новая таблица `fines` — как у документов, с FK на машину и каскадным удалением, но
 * **без пробега**: одометр на момент нарушения неизвестен, требовать его было бы выдумкой.
 * `photosPaths` — тот же JSON-список путей, что у остальных сущностей (фото и PDF вперемешку,
 * см. §12.1 техдока). Существующих данных миграция не касается: таблицы раньше не было.
 */
val MIGRATION_22_23 = object : Migration(22, 23) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `fines` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, " +
                "`date` INTEGER NOT NULL, " +
                "`amount` REAL NOT NULL, " +
                "`violationType` TEXT NOT NULL, " +
                "`customViolation` TEXT, " +
                "`location` TEXT, " +
                "`decisionNumber` TEXT, " +
                "`issuer` TEXT, " +
                "`discountUntil` INTEGER, " +
                "`isPaid` INTEGER NOT NULL, " +
                "`paidDate` INTEGER, " +
                "`paidAmount` REAL, " +
                "`photosPaths` TEXT, " +
                "`notes` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_fines_carId` ON `fines` (`carId`)")
    }
}

/**
 * `accidents.compensationPaid` — компенсация, выплаченная пострадавшему, когда виновник
 * сам пользователь.
 *
 * Колонка **nullable без значения по умолчанию**: у существующих записей остаётся NULL —
 * «не указана». Ноль здесь соврал бы, что компенсации не было, а её просто не спрашивали.
 * Данных миграция не трогает, и старое ДТП открывается на редактирование как раньше —
 * поле в форме просто пустое, пока его не заполнят.
 */
val MIGRATION_23_24 = object : Migration(23, 24) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE accidents ADD COLUMN compensationPaid REAL")
    }
}


/**
 * Объём бака и расход без «полного бака» (1.4.0).
 *
 * `cars.tankVolume` — бак, л (у электро — батарея, кВт·ч); `cars.gasTankVolume` — газовый
 * баллон. У существующих машин пусто: статистика попросит указать объём, а не выдумает его.
 * `refuelings.fuelDistanceKm` — км на этом топливе (для машин с ГБО).
 * Расход отдельных «полных баков» больше не считается — старые значения обнуляются,
 * чтобы нигде не всплывали.
 */
val MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE cars ADD COLUMN tankVolume REAL")
        db.execSQL("ALTER TABLE cars ADD COLUMN gasTankVolume REAL")
        db.execSQL("ALTER TABLE refuelings ADD COLUMN fuelDistanceKm INTEGER")
        db.execSQL("UPDATE refuelings SET fuelConsumption = NULL")
    }
}

/**
 * Расход масла (1.4.0): доливы, падение уровня перед заменой и объём MIN–MAX щупа.
 *
 * `oil_top_ups` — доливы моторного масла; к карточке масла не привязаны, интервал
 * определяется по пробегу. `consumables.oilLevelDropMl/oilLevelDropFraction` — насколько
 * упал уровень к замене; `cars.oilDipstickVolume` — литры между MIN и MAX,
 * `oilDipstickVolumeIsGuess` — пользователь выбрал «не знаю» (подставлен 1 л).
 */
val MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `oil_top_ups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, `date` INTEGER NOT NULL, `mileage` INTEGER NOT NULL, " +
                "`volume` REAL NOT NULL, `cost` REAL, `notes` TEXT, `createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_oil_top_ups_carId` ON `oil_top_ups` (`carId`)")
        db.execSQL("ALTER TABLE consumables ADD COLUMN oilLevelDropMl INTEGER")
        db.execSQL("ALTER TABLE consumables ADD COLUMN oilLevelDropFraction REAL")
        db.execSQL("ALTER TABLE cars ADD COLUMN oilDipstickVolume REAL")
        db.execSQL("ALTER TABLE cars ADD COLUMN oilDipstickVolumeIsGuess INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Платные дороги (1.4.0): раздел «Штрафы, платные дороги» получил вторую вкладку.
 *
 * Новая таблица `toll_payments` — отдельная сущность, не колонка у штрафов: статуса оплаты
 * и льготного срока у проезда нет. Как и штрафы, **без пробега**; FK на машину с каскадом.
 * Существующих данных миграция не касается: таблицы раньше не было.
 */
val MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `toll_payments` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, " +
                "`date` INTEGER NOT NULL, " +
                "`amount` REAL NOT NULL, " +
                "`roadName` TEXT, " +
                "`notes` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_toll_payments_carId` ON `toll_payments` (`carId`)")
    }
}

/**
 * Ремонт данных (1.4.0), схема не меняется: расходники, привязанные к ТО, которого в списке
 * этого ТО нет.
 *
 * Так их оставляла «замена на такой же» на экране расходника: новый расходник копировался
 * со старого вместе с `linkedMaintenanceId`. Он показывался в карточке старого ТО, но в его
 * `linkedConsumableIds` не попадал — и в статистике не считался нигде: не «отдельный», и не
 * внутри стоимости ТО. После удаления ТО ссылка повисала.
 *
 * Список ТО авторитетен (его восстанавливали миграции 19→20 и 20→21), а все пути, которые
 * ставят `linkedMaintenanceId`, добавляют расходник и в список. Поэтому «ссылается, но не
 * в списке» однозначно значит ошибочную привязку: снимаем её, расходник становится
 * отдельным, и его стоимость возвращается в статистику. Висячие ссылки на удалённые ТО
 * попадают сюда же (у несуществующего ТО списка нет).
 *
 * Сравнение по подстроке `,id,`, как в 19→20: id уникальны, совпадение однозначно; пробелы
 * в JSON-списке на всякий случай вычищаются.
 */
val MIGRATION_27_28 = object : Migration(27, 28) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "UPDATE consumables SET linkedMaintenanceId = NULL " +
                "WHERE linkedMaintenanceId IS NOT NULL AND NOT EXISTS (" +
                "SELECT 1 FROM breakdowns b WHERE b.id = consumables.linkedMaintenanceId " +
                "AND b.linkedConsumableIds IS NOT NULL " +
                "AND (',' || replace(replace(replace(b.linkedConsumableIds, '[', ''), ']', ''), ' ', '') || ',') " +
                "LIKE ('%,' || consumables.id || ',%'))"
        )
    }
}

/**
 * Количество штук в позиции (1.4.1): `parts.quantity` и `consumables.quantity`.
 *
 * Цена и стоимость по-прежнему хранят **сумму за позицию**, поэтому существующие записи
 * получают 1 и ничего не пересчитывают: каждая из них и была одной позицией с итоговой ценой.
 */
val MIGRATION_28_29 = object : Migration(28, 29) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE parts ADD COLUMN quantity INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE consumables ADD COLUMN quantity INTEGER NOT NULL DEFAULT 1")
    }
}

/**
 * Цена покупки автомобиля (1.5.0): `cars.purchasePrice`, ₽.
 *
 * Необязательная: у существующих машин её нет (NULL), и статистика не выдумывает её,
 * а просто не показывает доли расходов от стоимости машины.
 */
val MIGRATION_29_30 = object : Migration(29, 30) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE cars ADD COLUMN purchasePrice REAL")
    }
}

/**
 * Оценки рыночной стоимости машины (1.5.0): таблица `car_valuations`.
 *
 * Новая таблица без данных — у существующих машин оценок просто нет. Отдельной миграцией,
 * а не в 29→30: сборка с версией 30 уже могла попасть на устройство.
 */
val MIGRATION_30_31 = object : Migration(30, 31) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `car_valuations` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, " +
                "`date` INTEGER NOT NULL, " +
                "`marketMin` REAL, " +
                "`marketMax` REAL, " +
                "`ownEstimate` REAL NOT NULL, " +
                "`notes` TEXT, " +
                "`createdAt` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_car_valuations_carId` ON `car_valuations` (`carId`)")
    }
}

/**
 * «Полный бак» вернулся (после 1.5.0): `refuelings.isFullTank` снова участвует в расходе.
 *
 * С 1.4.0 по 1.5.0 поле не показывалось в форме, а сущность по умолчанию ставила `true` —
 * у всех заправок этого времени там `true`, хотя полного бака никто не отмечал. Отличить
 * настоящие отметки (до 1.4.0) от этих нельзя, поэтому сбрасываем все: расход до первых двух
 * новых полных заправок считается без полного бака, с погрешностью. Схема не меняется.
 */
val MIGRATION_31_32 = object : Migration(31, 32) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE refuelings SET isFullTank = 0")
    }
}

/**
 * Присадки, AdBlue и колёса (после 1.5.0).
 *
 * «Трансмиссионное масло» — категория формы ТО версий 1.1.0–1.2.0, дубль «Масло/жидкость КПП».
 * После слияния текущих масел могло стать два: текущим остаётся более свежее, остальные
 * закрываются его установкой. Машины без записей в старой категории не трогаем.
 */
val MIGRATION_32_33 = object : Migration(32, 33) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE consumables ADD COLUMN additiveName TEXT")
        db.execSQL("ALTER TABLE consumables ADD COLUMN additiveCost REAL")
        db.execSQL("ALTER TABLE refuelings ADD COLUMN additiveName TEXT")
        db.execSQL("ALTER TABLE refuelings ADD COLUMN additiveCost REAL")
        db.execSQL("ALTER TABLE refuelings ADD COLUMN adBlueLiters REAL")
        db.execSQL("ALTER TABLE refuelings ADD COLUMN adBlueCost REAL")

        val old = "Трансмиссионное масло"
        val current = "Масло/жидкость КПП"
        val cars = db.query("SELECT DISTINCT carId FROM consumables WHERE category = '$old'").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
        db.execSQL("UPDATE consumables SET category = '$current' WHERE category = '$old'")
        cars.forEach { carId ->
            val active = db.query(
                "SELECT id, installationMileage, installationDate FROM consumables " +
                    "WHERE carId = $carId AND category = '$current' AND isActive = 1 " +
                    "ORDER BY installationMileage DESC, installationDate DESC, id DESC"
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(Triple(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))) }
            }
            active.zipWithNext().forEach { (newer, older) ->
                db.execSQL(
                    "UPDATE consumables SET isActive = 0, replacementMileage = ${newer.second}, " +
                        "replacementDate = ${maxOf(newer.third, older.third)} WHERE id = ${older.first}"
                )
            }
        }

        val car = "FOREIGN KEY(`carId`) REFERENCES `cars`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE "
        val item = "FOREIGN KEY(`itemId`) REFERENCES `wheel_items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE "
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wheel_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, `season` TEXT NOT NULL, `name` TEXT, `notes` TEXT, `archivedDate` INTEGER, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, $car)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wheel_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, `setId` INTEGER, `kind` TEXT NOT NULL, `position` TEXT, `quantity` INTEGER NOT NULL, " +
                "`manufacturer` TEXT, `model` TEXT, `size` TEXT, `loadIndex` TEXT, `speedIndex` TEXT, `marking` TEXT, " +
                "`discType` TEXT, `diameter` TEXT, `width` TEXT, `offset` TEXT, `boltPattern` TEXT, `centerBore` TEXT, " +
                "`initialKm` INTEGER NOT NULL, `purchaseDate` INTEGER NOT NULL, `purchaseMileage` INTEGER NOT NULL, `cost` REAL, " +
                "`replacementIntervalMileage` INTEGER, `replacementIntervalDays` INTEGER, `retiredDate` INTEGER, " +
                "`retiredMileage` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, $car)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `wheel_usages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, `itemId` INTEGER NOT NULL, `fromDate` INTEGER NOT NULL, `fromMileage` INTEGER NOT NULL, " +
                "`toDate` INTEGER, `toMileage` INTEGER, $car, $item)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `tread_measurements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`carId` INTEGER NOT NULL, `itemId` INTEGER NOT NULL, `date` INTEGER NOT NULL, `mileage` INTEGER NOT NULL, " +
                "`depthMm` REAL NOT NULL, $car, $item)"
        )
        listOf("wheel_sets", "wheel_items", "wheel_usages", "tread_measurements").forEach {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_${it}_carId` ON `$it` (`carId`)")
        }
        listOf("wheel_usages", "tread_measurements").forEach {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_${it}_itemId` ON `$it` (`itemId`)")
        }
    }
}

/**
 * 33 → 34: действующие «Шины» из расходников становятся комплектом на машине. Сезона в них не
 * было — его попросит указать приложение. Цена остаётся в расходнике (он уходит в историю), новая
 * запись только ссылается на него: иначе деньги посчитались бы дважды или пропали из ТО.
 */
val MIGRATION_33_34 = object : Migration(33, 34) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE wheel_items ADD COLUMN sourceConsumableId INTEGER")

        class Tires(val id: Long, val carId: Long, val mileage: Long, val date: Long)
        val active = db.query(
            "SELECT id, carId, installationMileage, installationDate FROM consumables " +
                "WHERE category = 'Шины' AND isActive = 1 ORDER BY carId, installationMileage DESC, installationDate DESC, id DESC"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Tires(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2), cursor.getLong(3)))
            }
        }
        val now = System.currentTimeMillis()
        fun close(tires: Tires, mileage: Long, date: Long) = db.execSQL(
            "UPDATE consumables SET isActive = 0, replacementMileage = ${maxOf(mileage, tires.mileage)}, " +
                "replacementDate = ${maxOf(date, tires.date)} WHERE id = ${tires.id}"
        )
        active.groupBy { it.carId }.forEach { (carId, tires) ->
            tires.zipWithNext().forEach { (newer, older) -> close(older, newer.mileage, newer.date) }
            val current = tires.first()
            // Колёса уже завели сами: второй комплект на машине стоять не может
            val mounted = db.query(
                "SELECT fromMileage, fromDate FROM wheel_usages WHERE carId = $carId AND toMileage IS NULL ORDER BY fromMileage LIMIT 1"
            ).use { if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else null }
            if (mounted != null) {
                close(current, mounted.first, mounted.second)
                return@forEach
            }
            db.execSQL(
                "INSERT INTO wheel_sets (carId, season, notes, createdAt, updatedAt) " +
                    "SELECT carId, 'UNKNOWN', notes, $now, $now FROM consumables WHERE id = ${current.id}"
            )
            db.execSQL(
                "INSERT INTO wheel_items (carId, setId, kind, quantity, manufacturer, initialKm, purchaseDate, purchaseMileage, " +
                    "replacementIntervalMileage, replacementIntervalDays, sourceConsumableId, createdAt, updatedAt) " +
                    "SELECT carId, last_insert_rowid(), 'TIRE', 4, manufacturer, 0, installationDate, installationMileage, " +
                    "replacementIntervalMileage, replacementIntervalDays, id, $now, $now FROM consumables WHERE id = ${current.id}"
            )
            db.execSQL(
                "INSERT INTO wheel_usages (carId, itemId, fromDate, fromMileage) " +
                    "VALUES ($carId, last_insert_rowid(), ${current.date}, ${current.mileage})"
            )
            db.execSQL("UPDATE consumables SET isActive = 0 WHERE id = ${current.id}")
        }
    }
}
