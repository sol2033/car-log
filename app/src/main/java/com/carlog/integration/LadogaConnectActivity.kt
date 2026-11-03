package com.carlog.integration

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.carlog.R

/** Единственная точка выдачи разрешения. Сама база другим приложениям не открыта. */
class LadogaConnectActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage != "ru.vazlab.vazlab") { finish(); return }
        Thread {
            try {
                val cars = LadogaData.cars(this)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (cars.length() == 0) {
                        AlertDialog.Builder(this).setMessage(R.string.ladoga_no_cars)
                            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                            .setOnCancelListener { finish() }.show()
                        return@runOnUiThread
                    }
                    val labels = Array(cars.length()) { i -> cars.getJSONObject(i).let {
                        val year = if (it.isNull("year")) getString(R.string.ladoga_unknown_year) else it.getString("year")
                        val plate = if (it.isNull("licensePlate")) "" else it.getString("licensePlate")
                        "${it.getString("brand")} ${it.getString("model")} ($year)" +
                            (if (plate.isBlank()) "" else " · $plate") + "\n" +
                            getString(R.string.ladoga_car_identity, it.getLong("id"), it.getLong("currentMileage"))
                    } }
                    AlertDialog.Builder(this).setTitle(R.string.ladoga_select_car)
                        .setItems(labels) { _, index ->
                            val car = cars.getJSONObject(index)
                            AlertDialog.Builder(this).setTitle(labels[index])
                                .setMessage(R.string.ladoga_consent)
                                .setPositiveButton(R.string.ladoga_allow) { _, _ ->
                                    val uri = Uri.parse("content://com.carlog.ladoga/snapshot/${car.getLong("id")}/${car.getLong("createdAt")}")
                                    setResult(RESULT_OK, Intent().setData(uri).addFlags(
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
                                    finish()
                                }
                                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                                .setOnCancelListener { finish() }.show()
                        }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                        .setOnCancelListener { finish() }.show()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) AlertDialog.Builder(this)
                        .setMessage(R.string.ladoga_read_error)
                        .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                        .setOnCancelListener { finish() }.show()
                }
            }
        }.start()
    }
}
