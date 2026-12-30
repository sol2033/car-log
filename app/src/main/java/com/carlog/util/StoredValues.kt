package com.carlog.util

import android.content.Context
import androidx.annotation.StringRes
import com.carlog.R

/**
 * Подписи значений, которые лежат в базе по-русски: топливо, кузов, категории, типы документов.
 *
 * В базу всегда уходит само значение — по нему идут расчёты, фильтры и обмен с «Ладогой», —
 * а на языке приложения показывается только подпись. Новое значение в списке выбора
 * добавляется и сюда: за полнотой следит `StoredValuesTest`.
 */
object StoredValues {

    val labels: Map<String, Int> = mapOf(
        // Топливо и газ
        "Бензин" to R.string.stored_fuel_gasoline,
        "Дизель" to R.string.stored_fuel_diesel,
        "Электро" to R.string.stored_fuel_electric,
        "Электричество" to R.string.stored_fuel_electricity,
        "Газ" to R.string.stored_fuel_gas,
        "Метан (CNG)" to R.string.stored_fuel_methane,
        "Пропан-бутан" to R.string.stored_fuel_propane,
        "АИ-92" to R.string.stored_fuel_ai92,
        "АИ-92+" to R.string.stored_fuel_ai92_plus,
        "АИ-95" to R.string.stored_fuel_ai95,
        "АИ-95+" to R.string.stored_fuel_ai95_plus,
        "АИ-100" to R.string.stored_fuel_ai100,
        // Единицы объёма топлива
        "л" to R.string.stored_unit_l,
        "м³" to R.string.stored_unit_m3,
        "кВт·ч" to R.string.stored_unit_kwh,
        // Коробка, привод, кузов
        "Автомат" to R.string.transmission_automatic,
        "Механика" to R.string.transmission_manual,
        "Робот" to R.string.transmission_robot,
        "Вариатор" to R.string.transmission_cvt,
        "Передний" to R.string.drive_fwd,
        "Задний" to R.string.drive_rwd,
        "Полный" to R.string.drive_awd,
        "Седан" to R.string.stored_body_sedan,
        "Хэтчбек" to R.string.stored_body_hatchback,
        "Универсал" to R.string.stored_body_wagon,
        "Купе" to R.string.stored_body_coupe,
        "Кабриолет" to R.string.stored_body_convertible,
        "Родстер" to R.string.stored_body_roadster,
        "Тарга" to R.string.stored_body_targa,
        "Лимузин" to R.string.stored_body_limousine,
        "Внедорожник" to R.string.stored_body_suv,
        "Кроссовер" to R.string.stored_body_crossover,
        "Пикап" to R.string.stored_body_pickup,
        "Фургон" to R.string.stored_body_van,
        "Минивэн" to R.string.stored_body_minivan,
        "Микроавтобус" to R.string.stored_body_minibus,
        "Компактвэн" to R.string.stored_body_compact_mpv,
        // Категории расходов
        "Самомойка" to R.string.stored_expense_self_wash,
        "Аксессуары" to R.string.stored_expense_accessories,
        "Автозвук" to R.string.stored_expense_car_audio,
        "Детейлинг салона" to R.string.stored_expense_interior_detailing,
        "Диски" to R.string.stored_expense_wheels,
        "Шины" to R.string.stored_tires,
        "Другие" to R.string.stored_expense_other,
        // Категории расходников
        "Другое" to R.string.stored_other,
        "Долив масла" to R.string.stored_oil_top_up,
        "Масло в двигателе" to R.string.stored_engine_oil,
        "Масло/жидкость КПП" to R.string.stored_transmission_fluid,
        "Тормозная жидкость" to R.string.stored_brake_fluid,
        "Охлаждающая жидкость" to R.string.stored_coolant,
        "Фильтр масляный" to R.string.stored_oil_filter,
        "Фильтр воздушный" to R.string.stored_air_filter,
        "Фильтр топливный" to R.string.stored_fuel_filter,
        "Фильтр салонный" to R.string.stored_cabin_filter,
        "Колодки тормозные передние" to R.string.stored_brake_pads_front,
        "Колодки тормозные задние" to R.string.stored_brake_pads_rear,
        "Аккумулятор" to R.string.stored_battery,
        "Масло в раздаточной коробке" to R.string.stored_transfer_case_oil,
        "Масло в переднем мосту" to R.string.stored_front_axle_oil,
        "Масло в заднем мосту" to R.string.stored_rear_axle_oil,
        "Жидкость ГУР" to R.string.stored_power_steering_fluid,
        "Жидкость омывателя" to R.string.stored_washer_fluid,
        "Присадки в топливо" to R.string.stored_fuel_additives,
        "Присадки в масло моторное" to R.string.stored_engine_oil_additives,
        "Присадки в масло трансмиссионное" to R.string.stored_transmission_oil_additives,
        "AdBlue/DEF" to R.string.stored_adblue,
        "Фильтр АКПП/вариатора" to R.string.stored_transmission_filter,
        "Фильтр грубой очистки топлива" to R.string.stored_fuel_prefilter,
        "Свечи зажигания" to R.string.stored_spark_plugs,
        "Свечи накаливания" to R.string.stored_glow_plugs,
        "Высоковольтные провода/катушки зажигания" to R.string.stored_ignition_wires,
        "Ремень навесного оборудования" to R.string.stored_accessory_belt,
        "Фильтры ГБО" to R.string.stored_gas_filters,
        "Лампы ближнего света" to R.string.stored_low_beam_bulbs,
        "Лампы дальнего света" to R.string.stored_high_beam_bulbs,
        "Ролики и натяжители ГРМ" to R.string.stored_timing_tensioners,
        "Ролики и натяжители навесного оборудования" to R.string.stored_accessory_tensioners,
        "Шиномонтаж" to R.string.stored_tire_service,
        "Ремень ГРМ" to R.string.stored_timing_belt,
        "Цепь ГРМ" to R.string.stored_timing_chain,
        "Ремень генератора" to R.string.stored_alternator_belt,
        "Ремень компрессора кондиционера" to R.string.stored_ac_belt,
        "Ремень насоса ГУР" to R.string.stored_power_steering_belt,
        "Ремень водяного насоса" to R.string.stored_water_pump_belt,
        "Ремень вентилятора" to R.string.stored_fan_belt,
        "Натяжители и ролики ремней" to R.string.stored_belt_tensioners,
        "Тормозные диски передние" to R.string.stored_brake_discs_front,
        "Тормозные диски задние" to R.string.stored_brake_discs_rear,
        "Тормозные барабаны передние" to R.string.stored_brake_drums_front,
        "Тормозные барабаны задние" to R.string.stored_brake_drums_rear,
        "Щётки стеклоочистителя лобового стекла" to R.string.stored_wipers_front,
        "Щётки стеклоочистителя заднего стекла" to R.string.stored_wipers_rear,
        "Лампы передних фар" to R.string.stored_headlight_bulbs,
        "Лампы задних фонарей" to R.string.stored_tail_light_bulbs,
        // Документы и штрафы
        "ОСАГО" to R.string.stored_osago,
        "КАСКО" to R.string.stored_kasko,
        "Транспортный налог" to R.string.stored_vehicle_tax,
        "Превышение скорости" to R.string.stored_fine_speeding,
        "Парковка и остановка" to R.string.stored_fine_parking,
        "Проезд на запрещающий сигнал" to R.string.stored_fine_red_light,
        "Стоп-линия" to R.string.stored_fine_stop_line,
        "Выезд на встречную полосу" to R.string.stored_fine_oncoming_lane,
        "Знак или разметка" to R.string.stored_fine_road_sign,
        "Ремень безопасности" to R.string.stored_fine_seat_belt,
        "Телефон за рулём" to R.string.stored_fine_phone,
        "Тонировка" to R.string.stored_fine_tinting,
        "Отсутствие ОСАГО" to R.string.stored_fine_no_insurance,
        "Техническая неисправность" to R.string.stored_fine_malfunction,
        // Валюты
        "Российский рубль" to R.string.stored_currency_rub,
        "Доллар США" to R.string.stored_currency_usd,
        "Евро" to R.string.stored_currency_eur,
        "Казахстанский тенге" to R.string.stored_currency_kzt,
        "Белорусский рубль" to R.string.stored_currency_byn
    )

    /** null — значение ввёл пользователь, показываем как есть */
    @StringRes
    fun labelRes(value: String): Int? = labels[value]
}

/** Подпись там, где нет Compose: уведомления */
fun Context.storedLabel(value: String): String =
    StoredValues.labelRes(value)?.let(::getString) ?: value
