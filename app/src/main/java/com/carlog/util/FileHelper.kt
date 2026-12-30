package com.carlog.util

import android.graphics.Canvas
import android.graphics.Color
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.carlog.data.backup.PART_SUFFIX
import com.carlog.data.backup.RollbackMedia
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

object FileHelper {

    /** Максимальный размер большей стороны сохраняемого фото, px */
    private const val MAX_IMAGE_DIMENSION = 2048

    /** Качество JPEG при пережатии */
    private const val JPEG_QUALITY = 85

    /**
     * Копирует фото из content:// URI во внутреннее хранилище приложения.
     * Изображение пережимается (длинная сторона ≤ 2048 px, JPEG 85%) — это в разы
     * сокращает объём хранилища и размеров бэкапов. Поворот из EXIF запекается в пиксели.
     * Если пережать не удалось — файл копируется как есть (прежнее поведение).
     * @return путь к сохранённому файлу или null при ошибке
     */
    fun saveImageToInternalStorage(context: Context, uri: Uri): String? {
        var unfinished: File? = null
        return try {
            // Создаём директорию для фото, если её нет
            val photosDir = File(context.filesDir, "photos")
            if (!photosDir.exists()) {
                photosDir.mkdirs()
            }

            // Генерируем уникальное имя файла
            val fileName = "IMG_${UUID.randomUUID()}.jpg"
            // Пишем под временным именем: копия на Диск сверяется по именам, и обрезок,
            // попавший туда под настоящим, уже никогда не заменился бы целым файлом
            val target = File(photosDir, fileName)
            val outputFile = File(target.path + PART_SUFFIX)
            unfinished = outputFile

            val saved = try {
                saveCompressed(context, uri, outputFile)
            } catch (e: Exception) {
                DiagnosticLog.recordError(DiagnosticArea.PHOTO, "photo_compress_failed", e)
                false
            } catch (e: OutOfMemoryError) {
                false
            }

            if (!saved) {
                // Фолбэк: копируем оригинал без пережатия
                val inputStream = context.contentResolver.openInputStream(uri) ?: return null
                inputStream.use { input ->
                    FileOutputStream(outputFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }

            publish(outputFile, target)
            unfinished = null
            target.absolutePath

        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "photo_save_failed", e)
            null
        } finally {
            // Недописанный файл никому не принадлежит: ни одна запись на него не сошлётся
            unfinished?.delete()
        }
    }

    /** Дописанный файл получает своё имя одним действием */
    private fun publish(part: File, target: File) {
        if (!part.renameTo(target)) throw IOException("rename failed")
    }

    private fun saveCompressed(context: Context, uri: Uri, outputFile: File): Boolean {
        val resolver = context.contentResolver

        // 1. Узнаём размеры без загрузки пикселей
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream здесь всегда возвращает null — ответ лежит в bounds. Раньше этот null
        // принимался за неудачу, и вместо сжатого снимка сохранялся оригинал
        val header = resolver.openInputStream(uri) ?: return false
        header.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

        // 2. Декодируем с прореживанием до ближайшей степени двойки
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return false

        // 3. Запекаем EXIF-поворот, иначе после пережатия фото будет лежать на боку
        val rotated = applyExifRotation(resolver, uri, bitmap)

        // 4. Если после inSampleSize сторона всё ещё больше лимита — досжимаем точно
        val finalBitmap = onWhite(scaleDownIfNeeded(rotated))

        val written = FileOutputStream(outputFile).use { out ->
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
        finalBitmap.recycle()
        return written
    }

    /** JPEG прозрачности не знает: у скриншота или схемы в PNG фон становился чёрным */
    internal fun onWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val result = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        bitmap.recycle()
        return result
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var inSampleSize = 1
        while (maxOf(width, height) / (inSampleSize * 2) >= MAX_IMAGE_DIMENSION) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    private fun applyExifRotation(
        resolver: android.content.ContentResolver,
        uri: Uri,
        bitmap: Bitmap
    ): Bitmap {
        val orientation = try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }

        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result != bitmap) bitmap.recycle()
        return result
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_IMAGE_DIMENSION) return bitmap

        val scale = MAX_IMAGE_DIMENSION.toFloat() / maxSide
        val result = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (result != bitmap) bitmap.recycle()
        return result
    }

    /**
     * Копирует документ (PDF) из content:// URI во внутреннее хранилище приложения.
     * Папка documents/ входит в бэкапы вместе с photos/.
     * @return путь к сохранённому файлу или null при ошибке
     */
    fun saveDocumentToInternalStorage(context: Context, uri: Uri): String? {
        var unfinished: File? = null
        return try {
            val documentsDir = File(context.filesDir, "documents")
            if (!documentsDir.exists()) {
                documentsDir.mkdirs()
            }

            val target = File(documentsDir, "DOC_${UUID.randomUUID()}.pdf")
            val outputFile = File(target.path + PART_SUFFIX)
            unfinished = outputFile
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            inputStream.use { input ->
                FileOutputStream(outputFile).use { output ->
                    input.copyTo(output)
                }
            }
            publish(outputFile, target)
            unfinished = null
            target.absolutePath
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "document_save_failed", e)
            null
        } finally {
            unfinished?.delete()
        }
    }

    /**
     * Открывает PDF во внешнем просмотрщике.
     * Понимает и путь к файлу во внутреннем хранилище (через FileProvider),
     * и старый формат — сырой content:// URI (записи до v1.2.0; доступ мог протухнуть).
     * @return false, если открыть не удалось (нет просмотрщика / потерян доступ)
     */
    fun openPdf(context: Context, path: String): Boolean {
        return try {
            val uri = if (path.startsWith("content://")) {
                Uri.parse(path)
            } else {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    File(path)
                )
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "document_open_failed", e)
            false
        }
    }

    /**
     * Копия файла записи рядом с оригиналом, под новым уникальным именем с тем же префиксом
     * (`IMG_`, `DOC_`): бэкап опирается на то, что имена не повторяются.
     *
     * Нужна, когда одна запись становится двумя (поломка части позиции): у каждой должны
     * быть свои файлы, иначе удаление одной стёрло бы фото у другой.
     * Сырой `content://` старых записей не копируется — он приложению не принадлежит
     * и не удаляется, так что его можно разделить. null — файла нет или копия не удалась.
     */
    fun copyFile(path: String): String? {
        if (path.startsWith("content://")) return path
        var unfinished: File? = null
        return try {
            val source = File(path)
            if (!source.exists()) return null
            val prefix = source.name.substringBefore('_', missingDelimiterValue = "FILE")
            val extension = source.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
            val target = File(source.parentFile, "${prefix}_${UUID.randomUUID()}$extension")
            val part = File(target.path + PART_SUFFIX)
            unfinished = part
            source.copyTo(part)
            publish(part, target)
            unfinished = null
            target.absolutePath
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "file_copy_failed", e)
            null
        } finally {
            unfinished?.delete()
        }
    }

    /**
     * Удаляет файлы записи (фото/документы), пропуская сырые `content://` URI старых
     * записей — такие файлы приложению не принадлежат.
     */
    fun deleteFiles(paths: List<String>?) {
        paths?.forEach { path ->
            if (!path.startsWith("content://")) deleteFile(path)
        }
    }

    /**
     * Удаляет файл по пути
     */
    fun deleteFile(filePath: String): Boolean {
        return try {
            val file = File(filePath)
            if (file.exists()) {
                // Файл нужен отложенным данным — откат вернёт его вместе с записью
                RollbackMedia.keep(file) || file.delete()
            } else {
                false
            }
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "file_delete_failed", e)
            false
        }
    }
}
