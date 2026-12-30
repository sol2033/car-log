package com.carlog.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** BUG-213: сжатие фото на настоящем декодере — под JVM его нет */
@RunWith(AndroidJUnit4::class)
class PhotoCompressionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val created = mutableListOf<File>()

    @After
    fun tearDown() = created.forEach { it.delete() }

    private fun source(name: String, bitmap: Bitmap, format: Bitmap.CompressFormat): File =
        File(context.cacheDir, name).also { file ->
            created += file
            file.outputStream().use { bitmap.compress(format, 100, it) }
        }

    private fun save(file: File): File =
        File(FileHelper.saveImageToInternalStorage(context, Uri.fromFile(file))!!).also { created += it }

    @Test
    fun largePhotoIsScaledRotatedAndLosesExif() {
        val file = source("big.jpg", Bitmap.createBitmap(4_000, 2_000, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.JPEG)
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(55.75, 37.61)
            saveAttributes()
        }

        val saved = save(file)

        val bitmap = BitmapFactory.decodeFile(saved.path)
        assertTrue("${bitmap.width}x${bitmap.height}", maxOf(bitmap.width, bitmap.height) <= 2_048)
        assertTrue("снимок повёрнут", bitmap.height > bitmap.width)
        assertNull("геометка не сохраняется", ExifInterface(saved.path).latLong)
    }

    @Test
    fun transparentPngGetsWhiteBackground() {
        val file = source("clear.png", Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.PNG)
        val pixel = BitmapFactory.decodeFile(save(file).path).getPixel(50, 50)
        assertEquals(255.0, Color.red(pixel).toDouble(), 5.0)
    }
}
