package com.carlog.presentation.screens.language

import androidx.lifecycle.ViewModel
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ignoringDiskErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class LanguageSelectionViewModel @Inject constructor(
    private val appPreferences: AppPreferences
) : ViewModel() {

    /** @return отличается ли язык от того, с которым запущена Activity: тогда её надо пересоздать */
    suspend fun selectLanguage(languageCode: String): Boolean {
        val changed = appPreferences.getLanguageSync() != languageCode
        val saved = ignoringDiskErrors { appPreferences.setLanguage(languageCode) }
        // НЕ вызываем setFirstLaunchCompleted() здесь - только после Welcome screen
        return changed && saved
    }
}
