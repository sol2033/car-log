package com.carlog.data.repository

import com.carlog.data.local.dao.CarDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.RefuelingDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.PartDao
import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.CarDocumentDao
import com.carlog.data.local.dao.ExpenseDao
import com.carlog.data.local.dao.FineDao
import com.carlog.data.local.dao.OilTopUpDao
import com.carlog.data.local.dao.WheelDao
import com.carlog.domain.model.Car
import com.carlog.util.FileHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CarRepository @Inject constructor(
    private val carDao: CarDao,
    private val breakdownDao: BreakdownDao,
    private val refuelingDao: RefuelingDao,
    private val consumableDao: ConsumableDao,
    private val partDao: PartDao,
    private val accidentDao: AccidentDao,
    private val expenseDao: ExpenseDao,
    private val carDocumentDao: CarDocumentDao,
    private val oilTopUpDao: OilTopUpDao,
    private val fineDao: FineDao,
    private val wheelDao: WheelDao,
    private val transaction: DbTransaction
) {
    fun getAllCars(): Flow<List<Car>> {
        return carDao.getAllCars()
    }
    
    fun getCarById(carId: Long): Flow<Car?> {
        return carDao.getCarById(carId)
    }
    
    suspend fun getCarByIdOnce(carId: Long): Car? {
        return carDao.getCarByIdOnce(carId)
    }
    
    suspend fun insertCar(car: Car): Long {
        return carDao.insertCar(car)
    }
    
    suspend fun updateCar(car: Car) {
        carDao.updateCar(car)
    }
    
    suspend fun deleteCar(car: Car) {
        // Записи машины удалит каскад на уровне БД, но файлы в хранилище так не исчезнут —
        // собираем их до удаления (потом спросить уже не у кого), а чистим после: если
        // удаление сорвётся, у оставшейся машины фото и PDF будут на месте
        val files = buildList {
            addAll(car.photosPaths.orEmpty())
            car.mainPhotoPath?.let { add(it) }
            partDao.getPartsByCarId(car.id).firstOrNull()?.forEach { addAll(it.photosPaths.orEmpty()) }
            breakdownDao.getBreakdownsByCarId(car.id).firstOrNull()?.forEach { addAll(it.photosPaths.orEmpty()) }
            accidentDao.getAccidentsByCarId(car.id).firstOrNull()?.forEach { accident ->
                addAll(accident.photosPaths.orEmpty())
                accident.documentPath?.let { add(it) }
            }
            carDocumentDao.getDocumentsByCarId(car.id).firstOrNull()?.forEach { document ->
                document.photoPath?.let { add(it) }
            }
            // Штрафы (с 1.3.0) сюда не добавили — фото и PDF постановлений удалённой машины
            // оставались в хранилище навсегда. У платных дорог вложений нет
            fineDao.getFinesByCarId(car.id).firstOrNull()?.forEach { addAll(it.photosPaths.orEmpty()) }
        }

        carDao.deleteCar(car)
        FileHelper.deleteFiles(files)
    }
    
    suspend fun updateMileage(carId: Long, mileage: Int) {
        carDao.updateMileage(carId, mileage, System.currentTimeMillis())
    }
    
    /**
     * Пользователь просит считать средний расход топлива заново (была пропущена заправка):
     * точкой отсчёта станет следующая добавленная заправка (§4.5 бизнес-логики).
     */
    suspend fun setFuelResetPending(carId: Long, pending: Boolean) {
        carDao.setFuelResetPending(carId, pending)
    }

    /**
     * Объём между MIN и MAX щупа. Точечный UPDATE, а не updateCar(снимок): снимок машины,
     * взятый экраном, мог устареть (пробег, флаги), и полная перезапись затёрла бы изменения
     */
    suspend fun setOilDipstickVolume(carId: Long, volume: Double, isGuess: Boolean) {
        carDao.setOilDipstickVolume(carId, volume, isGuess)
    }

    suspend fun isFuelResetPending(carId: Long): Boolean {
        return carDao.getCarByIdOnce(carId)?.fuelResetPending == true
    }

    suspend fun getCarsCount(): Int {
        return carDao.getCarsCount()
    }
    
    // Оптимизированное обновление пробега при добавлении/редактировании записи
    suspend fun updateCarMileageIfNeeded(carId: Long, newMileage: Int) {
        val currentCar = carDao.getCarByIdOnce(carId) ?: return
        
        // Если новый пробег не больше текущего - ничего не делаем
        if (newMileage <= currentCar.currentMileage) {
            return
        }
        
        // Обновляем пробег на новое значение
        updateMileage(carId, newMileage)
    }
    
    /**
     * Пробег после сохранения записи. [oldMileage] — пробег записи до правки (null — новая).
     *
     * Только поднимать мало: исправили опечатку «150 000» на «15 000» — и у машины навсегда
     * оставалось 150 000, хотя пробег — максимум по записям (§3.2). Если пробег записи
     * уменьшили, пересчитываем как после удаления (по прежнему значению), а потом
     * поднимаем по новому, как при добавлении (1.5.0).
     */
    suspend fun updateCarMileageAfterEdit(carId: Long, oldMileage: Int?, newMileage: Int) {
        if (oldMileage != null && newMileage < oldMileage) {
            updateCarMileageAfterDelete(carId, oldMileage)
        }
        updateCarMileageIfNeeded(carId, newMileage)
    }

    // Максимальный пробег, зафиксированный в записях машины (0 — если записей нет)
    suspend fun getMaxRecordedMileage(carId: Long): Int = recordedMaxMileages(carId).maxOrNull() ?: 0

    /**
     * Максимумы пробега по каждому виду записей машины; пусто — записей с пробегом нет.
     *
     * Один список на все пересчёты: раньше он был скопирован в три места и разошёлся —
     * пробег поломки запчасти видело только предупреждение об уменьшении пробега.
     */
    private suspend fun recordedMaxMileages(carId: Long): List<Int> = listOfNotNull(
        breakdownDao.getMaxMileage(carId),
        refuelingDao.getMaxMileage(carId),
        consumableDao.getMaxInstallationMileage(carId),
        consumableDao.getMaxReplacementMileage(carId),
        partDao.getMaxMileage(carId),
        partDao.getMaxBreakdownMileage(carId),
        accidentDao.getMaxMileage(carId),
        expenseDao.getMaxMileage(carId),
        oilTopUpDao.getMaxMileage(carId),
        wheelDao.getMaxMileage(carId)
    )

    // Сколько записей машины содержат пробег больше указанного
    suspend fun getRecordsCountAboveMileage(carId: Long, mileage: Int): Int {
        return breakdownDao.getCountAboveMileage(carId, mileage) +
            refuelingDao.getCountAboveMileage(carId, mileage) +
            consumableDao.getCountAboveMileage(carId, mileage) +
            partDao.getCountAboveMileage(carId, mileage) +
            accidentDao.getCountAboveMileage(carId, mileage) +
            expenseDao.getCountAboveMileage(carId, mileage) +
            oilTopUpDao.getCountAboveMileage(carId, mileage) +
            wheelDao.getCountAboveMileage(carId, mileage)
    }

    /**
     * Уменьшение пробега вручную (с экрана деталей машины, после подтверждения пользователем).
     * Пробег — производная величина (максимум по всем записям), поэтому одного обновления
     * `cars.currentMileage` недостаточно: записи с большим пробегом «прижимаются» к новому
     * значению, иначе `syncAllCarsMileage()` вернёт прежний максимум при следующем запуске.
     */
    suspend fun lowerMileageWithRecords(carId: Long, newMileage: Int) {
        val now = System.currentTimeMillis()

        // Всё или ничего: сбой посередине оставлял часть записей с прежним пробегом
        transaction.run {
            breakdownDao.clampMileageTo(carId, newMileage, now)
            refuelingDao.clampMileageTo(carId, newMileage, now)
            consumableDao.clampInstallationMileageTo(carId, newMileage, now)
            consumableDao.clampReplacementMileageTo(carId, newMileage, now)
            partDao.clampInstallMileageTo(carId, newMileage, now)
            partDao.clampBreakdownMileageTo(carId, newMileage, now)
            partDao.refreshMileageDriven(carId, now)
            accidentDao.clampMileageTo(carId, newMileage, now)
            expenseDao.clampMileageTo(carId, newMileage, now)
            oilTopUpDao.clampMileageTo(carId, newMileage, now)
            wheelDao.clampItemsTo(carId, newMileage, now)
            wheelDao.clampUsagesTo(carId, newMileage)
            wheelDao.clampTreadsTo(carId, newMileage)
            carDao.clampPurchaseMileage(carId, newMileage, now)

            updateMileage(carId, newMileage)
        }
    }

    /**
     * Форма машины с меньшим пробегом: карточка и записи — одной транзакцией. Раньше их было две,
     * и после сбоя между ними пробег машины был уже новым, а записи — со старым: следующий
     * запуск молча возвращал прежний пробег.
     */
    suspend fun updateCarLoweringMileage(car: Car) = transaction.run {
        updateCar(car)
        lowerMileageWithRecords(car.id, car.currentMileage)
    }

    // Оптимизированное обновление пробега после удаления записи
    suspend fun updateCarMileageAfterDelete(carId: Long, deletedMileage: Int) {
        val currentCar = carDao.getCarByIdOnce(carId) ?: return
        
        // Если удаленный пробег меньше текущего - ничего не делаем
        // Если равен или больше - пересчитываем максимум
        if (deletedMileage < currentCar.currentMileage) {
            return
        }
        
        // Ищем новый максимальный пробег через SQL MAX() - быстро!
        val recorded = recordedMaxMileages(carId)
        // Записей с пробегом не осталось — пересчитывать не из чего. Раньше пробег падал
        // до нуля: машину завели с пробегом 120 000, добавили и удалили одну заправку —
        // и в карточке «0 км», а с ним и весь отсчёт ресурса расходников
        if (recorded.isEmpty()) return

        // Ниже пробега при покупке машина откатиться не может
        val maxMileage = maxOf(recorded.max(), currentCar.purchaseMileage ?: 0)
        updateMileage(carId, maxMileage)
    }
    
    // Синхронизация пробега для всех автомобилей (для миграции существующих данных)
    suspend fun syncAllCarsMileage() {
        val cars = carDao.getAllCarsOnce()
        cars.forEach { car ->
            val maxMileage = recordedMaxMileages(car.id).maxOrNull()
            if (maxMileage != null && maxMileage > car.currentMileage) {
                updateMileage(car.id, maxMileage)
            }
        }
    }
}
