package com.carlog.data.local

import androidx.room.withTransaction

/**
 * Несколько записей в базу как одна операция: всё или ничего.
 *
 * Интерфейс, а не `withTransaction` напрямую, — чтобы репозитории проверялись JVM-тестами
 * без настоящей базы (в тесте блок просто выполняется).
 */
interface DbTransaction {
    suspend fun <R> run(block: suspend () -> R): R
}

class RoomDbTransaction(private val database: CarLogDatabase) : DbTransaction {
    override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction(block)
}
