package com.carlog.presentation.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavOptionsBuilder

/**
 * Переходы, которые срабатывают один раз.
 *
 * Уходящий экран ещё ~250 мс виден и принимает нажатия: двойной тап по «Назад» закрывал
 * и предыдущий экран (вплоть до пустого белого), а по карточке — открывал её дважды.
 *
 * Проверяется, что [from] всё ещё верхний в стеке, а не что он RESUMED: переход после
 * сохранения или удаления может прийти, когда приложение свёрнуто, и потерять его нельзя —
 * человек вернулся бы на экран уже удалённой записи.
 */
fun NavController.popFrom(from: NavBackStackEntry) {
    if (isCurrent(from)) popBackStack()
}

fun NavController.navigateFrom(
    from: NavBackStackEntry,
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {}
) {
    if (isCurrent(from)) navigate(route, builder)
}

/**
 * Уход со справки. Гараж под ней есть всегда, кроме первого запуска: новый его экземпляр
 * ложился поверх прежнего, и «Назад» из гаража открывал гараж.
 */
fun NavController.leaveAppInfo(from: NavBackStackEntry, isFirstTime: Boolean) {
    if (isFirstTime) {
        navigateFrom(from, Screen.CarList.route) { popUpTo(from.destination.id) { inclusive = true } }
    } else {
        popFrom(from)
    }
}

private fun NavController.isCurrent(entry: NavBackStackEntry): Boolean =
    currentBackStackEntry?.id == entry.id
