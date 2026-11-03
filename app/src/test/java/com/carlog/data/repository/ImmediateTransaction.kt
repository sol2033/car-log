package com.carlog.data.repository

import com.carlog.data.local.DbTransaction

/** Транзакция для JVM-тестов: блок просто выполняется, как в базе без сбоев */
object ImmediateTransaction : DbTransaction {
    override suspend fun <R> run(block: suspend () -> R): R = block()
}
