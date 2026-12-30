package com.carlog.data.backup

/**
 * Пути вложений в базе — полные (`/data/user/0/com.carlog/files/photos/IMG_1.jpg`), а папка
 * приложения у каждого профиля Android своя: во «Втором пространстве» или рабочем профиле это
 * `/data/user/10/…`. Копия, восстановленная там, искала фото в папке чужого профиля.
 */
object MediaPaths {

    /** Столбцы с путями вложений: один путь либо список строк в JSON */
    val COLUMNS = setOf("photosPaths", "mainPhotoPath", "photoPath", "documentPath")

    private val STORED = Regex("""(^|")/[^"]*?/files/(photos|documents)/([^/"]+)(?="|$)""")

    /**
     * Значение столбца с путями, переписанными на хранилище [filesDir]. Имена файлов остаются,
     * чужие ссылки (`content://`) и пути вне хранилища не меняются.
     */
    fun rebase(value: String, filesDir: String): String = STORED.replace(value) { match ->
        val (quote, folder, name) = match.destructured
        "$quote$filesDir/$folder/$name"
    }
}
