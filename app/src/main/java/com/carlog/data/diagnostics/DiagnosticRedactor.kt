package com.carlog.data.diagnostics

/**
 * Вычищает секреты и имена файлов пользователя из текста, попадающего в журнал.
 *
 * Зачем это обязательно: журнал задуман так, что пользователь **отправляет файл разработчику**
 * — почтой или через облако. Если в него попадёт OAuth-токен Яндекса или подписанная ссылка
 * загрузки, письмо станет ключом к чужому Яндекс.Диску, и любой, кто увидит его по дороге
 * (пересланное письмо, общая папка, скриншот), получит доступ к данным человека.
 * Поэтому чистим на входе в журнал, а не при экспорте: нет тайминга, при котором
 * секрет успел бы полежать в файле незачищенным.
 *
 * Чистая функция без Android — тестируется на JVM.
 */
object DiagnosticRedactor {

    private const val MASK = "***"

    /** `Authorization: OAuth <token>` */
    private val OAUTH_HEADER = Regex("""OAuth\s+\S+""", RegexOption.IGNORE_CASE)

    /** `#access_token=...` из OAuth-редиректа и `?access_token=...` из запросов */
    private val ACCESS_TOKEN = Regex("""access_token=[^&\s#]*""", RegexOption.IGNORE_CASE)

    /**
     * Query-строка любого URL. Ссылка на загрузку от Яндекса выглядит как
     * `https://uploader1g.disk.yandex.net/upload-target/...?hash=...&sign=...`
     * — сам по себе этот адрес даёт право писать в чужой Диск. Хост оставляем:
     * ради него журнал и заводился.
     */
    private val URL_QUERY = Regex("""(https?://[^\s?#]+)[?#]\S*""", RegexOption.IGNORE_CASE)

    /** Адрес файла у системного провайдера: в нём бывает имя файла. Кто провайдер — оставляем */
    private val CONTENT_URI = Regex("""(content://[^/\s]+)/[^\s,)}\]]+""", RegexOption.IGNORE_CASE)

    /**
     * Путь к файлу пользователя («/storage/emulated/0/Download/Договор Иванов.pdf: open failed»).
     * В именах бывают пробелы, поэтому путь тянется до двоеточия, стека или конца строки.
     * Папка самого приложения (`/data/…`) остаётся: имена там придумывает оно само.
     */
    private val USER_PATH = Regex(
        """(?:file://)?/(?:storage|sdcard|mnt|document|tree)/.*?(?=: | / at |\n|$)""", RegexOption.IGNORE_CASE
    )

    /**
     * Документ системного провайдера («primary:Download/Иванов Сергей полис.pdf»): слеша в начале
     * нет, и из имени с пробелами [USER_FILE_NAME] скрывал только последнее слово.
     */
    private val DOCUMENT_ID = Regex(
        """(?<![\w-])(?:primary|home|raw|[0-9A-F]{4}-[0-9A-F]{4}):(?=\S).*?(?=: | at /| / at |\n|$)""",
        RegexOption.IGNORE_CASE
    )

    /** Имя файла без пути; свои имена (`IMG_<uuid>.jpg`, `CarLog_Backup_…`) — не секрет */
    private val USER_FILE_NAME = Regex(
        """(?<![^\s"'«(=/])(?!(?:IMG_|DOC_|FILE_|CarLog_|car_log_|restore_|import_|before_restore))""" +
            """[^\s"'«»(=/:]+\.(pdf|jpe?g|png|webp|heic|gif|zip|db|docx?|xlsx?|txt)(?![\w.])""",
        RegexOption.IGNORE_CASE
    )

    fun redact(text: String?): String? {
        if (text.isNullOrEmpty()) return text
        return text
            .replace(OAUTH_HEADER, "OAuth $MASK")
            .replace(ACCESS_TOKEN, "access_token=$MASK")
            .replace(URL_QUERY) { match -> "${match.groupValues[1]}?$MASK" }
            .replace(CONTENT_URI) { match -> "${match.groupValues[1]}/$MASK" }
            .replace(DOCUMENT_ID, MASK)
            .replace(USER_PATH, MASK)
            .replace(USER_FILE_NAME) { match -> "$MASK.${match.groupValues[1]}" }
    }
}
