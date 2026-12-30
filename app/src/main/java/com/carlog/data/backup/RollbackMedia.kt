package com.carlog.data.backup

import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** На какие фото и PDF ссылается база: пути вида `photos/IMG_1.jpg` */
internal object MediaReferences {

    private val PATH = Regex("""/(photos|documents)/([^/"]+)""")

    fun inText(text: String): Sequence<String> =
        PATH.findAll(text).map { "${it.groupValues[1]}/${it.groupValues[2]}" }

    /**
     * Читает сам файл, а не Room: рабочая база к этому моменту закрыта, а копия может быть старой
     * версии. Просматриваются все текстовые столбцы — новый столбец с вложениями не потеряется.
     */
    fun read(database: File): Set<String> {
        // Свой обработчик: стандартный при повреждении удаляет файл базы
        val db = SQLiteDatabase.openDatabase(
            database.path, null,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            DatabaseErrorHandler { }
        )
        return db.use { read { sql -> db.rawQuery(sql, null) } }
    }

    /** То же по открытой базе: рабочую вторым соединением не открываем — оно меняло бы ей журнал */
    fun read(query: (String) -> Cursor): Set<String> {
        val tables = query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        return buildSet {
            tables.forEach { table ->
                val columns = query("PRAGMA table_info(`$table`)").use { cursor ->
                    val name = cursor.getColumnIndexOrThrow("name")
                    buildList { while (cursor.moveToNext()) add(cursor.getString(name)) }
                }
                columns.forEach { column ->
                    query(
                        "SELECT `$column` FROM `$table` WHERE typeof(`$column`) = 'text' " +
                            "AND (`$column` LIKE '%/photos/%' OR `$column` LIKE '%/documents/%')"
                    ).use { cursor -> while (cursor.moveToNext()) addAll(inText(cursor.getString(0))) }
                }
            }
        }
    }
}

/**
 * Фото и PDF точки отката. Раньше откладывалась только база, а файлы оставались общими:
 * - запись, удалённая после восстановления, уносила с собой файл, и откат возвращал её без фото;
 * - фото прежних данных лежали в хранилище навсегда и уезжали в каждую копию.
 *
 * Теперь файлы, которые нужны одной отложенной базе, лежат рядом с ней. В копии они не попадают,
 * откат возвращает их на место, а следующее восстановление удаляет вместе с прежней точкой.
 */
internal class RollbackMedia(
    private val filesDir: File,
    private val dir: File = File(filesDir, RestoreSafety.ROLLBACK_DIR)
) {
    private val list = File(dir, LIST_FILE)

    private fun filesIn(root: File): List<String> = FOLDERS.flatMap { folder ->
        File(root, folder).listFiles().orEmpty()
            .filter { it.isFile && !it.name.endsWith(PART_SUFFIX) }
            .map { "$folder/${it.name}" }
    }

    /** Новая точка отката: опись её вложений. Файлы прежней точки больше никому не нужны */
    fun start(referenced: Set<String>) {
        list.writeText(referenced.filter { File(filesDir, it).exists() }.joinToString("\n"))
        FOLDERS.forEach { File(dir, it).deleteRecursively() }
    }

    /** Вложения, нужные новым данным, — обратно в хранилище, если их там нет */
    fun bringBack(entries: Collection<String>) {
        if (!dir.exists()) return
        val kept = filesIn(dir).toSet()
        entries.toSet().filter { it in kept }.forEach { entry ->
            val target = File(filesDir, entry)
            if (!target.exists()) moveInto(File(dir, entry), target)
        }
    }

    fun bringBackAll() = bringBack(filesIn(dir))

    /** Файлы хранилища, на которые новые данные не ссылаются, переезжают к точке отката */
    fun stashExcept(referenced: Set<String>) {
        filesIn(filesDir).filter { it !in referenced }.forEach { moveInto(File(filesDir, it), File(dir, it)) }
    }

    /** Сколько вложений отложенной базы так и не нашлось; без описи — из [referenced] */
    fun missing(referenced: Set<String>): Int {
        val expected = if (list.exists()) list.readLines().filter { it.isNotEmpty() } else referenced
        return expected.count { !File(filesDir, it).exists() }
    }

    /** После отката: файлы отменённых данных не нужны никому */
    fun deleteExcept(referenced: Set<String>) {
        filesIn(filesDir).filter { it !in referenced }.forEach { File(filesDir, it).delete() }
    }

    companion object {
        private const val LIST_FILE = "media.txt"
        private val FOLDERS = listOf("photos", "documents")

        /**
         * Запись удаляют, а её файл нужен точке отката — откладываем его вместо удаления.
         * @return false — точке он не нужен, удалять можно
         */
        fun keep(file: File): Boolean {
            val folder = file.parentFile ?: return false
            val filesDir = folder.parentFile ?: return false
            if (folder.name !in FOLDERS || !file.exists()) return false
            val media = RollbackMedia(filesDir)
            val entry = "${folder.name}/${file.name}"
            if (!media.list.exists() || entry !in media.list.readLines()) return false
            moveInto(file, File(media.dir, entry))
            return true
        }
    }
}
