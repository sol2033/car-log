package com.carlog.data.backup

/**
 * Какие копии на Диске удаляет этот телефон.
 *
 * Диск бывает общим: новый телефон с парой записей делал три копии и вытеснял ими все копии
 * старого. Поэтому имя снимка несёт метку, и «три последние» считаются только среди своих.
 * Метка своя у каждой установки приложения ([installRecord]). Чистые функции над именами файлов.
 */
object BackupRotation {

    private val NAME = Regex("${YandexDiskApi.BACKUP_PREFIX}.+?(?:_d([0-9a-f]{8}))?\\.zip")

    /** Часть имени снимка и его описи: время и метка устройства */
    fun stamp(timestamp: String, deviceTag: String): String = "${timestamp}_d$deviceTag"

    /** Метка устройства из имени; null — копия сделана до появления меток */
    fun deviceOf(fileName: String): String? =
        NAME.matchEntire(fileName)?.groupValues?.get(1)?.ifEmpty { null }

    /**
     * Метка для имён копий: одна на установку приложения, а не на телефон. ANDROID_ID переживает
     * переустановку, и три копии почти пустой базы, заведённой после неё, удаляли с Диска
     * все прежние хорошие.
     *
     * @param stored что записано в настройках: `<метка телефона>:<метка установки>`
     * @param phoneTag метка телефона — хеш ANDROID_ID
     * @param madeCopiesBefore эта установка уже делала копии до появления своей метки: их имена
     * несут метку телефона, и ротация обязана их узнавать
     * @return строка для настроек; сама метка — [tagFrom]
     */
    fun installRecord(stored: String?, phoneTag: String, madeCopiesBefore: Boolean, random: () -> String): String =
        // Настройки, приехавшие с другого телефона, его копий нам не отдают
        stored?.takeIf { it.substringBefore(':') == phoneTag && ':' in it }
            ?: "$phoneTag:${if (stored == null && madeCopiesBefore) phoneTag else random()}"

    fun tagFrom(installRecord: String): String = installRecord.substringAfter(':')

    /**
     * @param newestFirst имена копий от новых к старым
     * @param ownsUntagged копии без метки — свои (приложение делало их до обновления);
     * на новом телефоне они чужие, и трогать их нельзя
     */
    fun toDelete(newestFirst: List<String>, deviceTag: String, ownsUntagged: Boolean, keep: Int): List<String> =
        newestFirst.filter { name ->
            when (val device = deviceOf(name)) {
                null -> ownsUntagged
                else -> device == deviceTag
            }
        }.drop(keep)
}
