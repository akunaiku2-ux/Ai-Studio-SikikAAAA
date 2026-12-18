package app.aistudio.mobile.platform.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.aistudio.mobile.contract.PreferencesRepository
import app.aistudio.mobile.contract.ThemeMode
import app.aistudio.mobile.contract.UiPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.uiDataStore: DataStore<Preferences> by preferencesDataStore(name = "aistudio_ui_prefs")

class PreferencesRepositoryImpl(context: Context) : PreferencesRepository {
    private val dataStore = context.applicationContext.uiDataStore

    override val ui: Flow<UiPreferences> = dataStore.data
        .catch { e ->
            // Berkas DataStore korup (mis. proses mati saat menulis) tidak
            // boleh menghentikan UI yang mengoleksi preferensi: mulai dari
            // kosong (default) — pola resmi DataStore untuk IOException.
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
        UiPreferences(
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[KEY_THEME] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            dynamicColor = prefs[KEY_DYNAMIC] ?: true,
            accentId = prefs[KEY_ACCENT] ?: UiPreferences().accentId,
            reduceAnimations = prefs[KEY_REDUCE] ?: false,
            wrapCode = prefs[KEY_WRAP] ?: false,
        )
    }

    override suspend fun update(transform: (UiPreferences) -> UiPreferences) {
        val updated = transform(ui.first())
        dataStore.edit { prefs ->
            prefs[KEY_THEME] = updated.themeMode.name
            prefs[KEY_DYNAMIC] = updated.dynamicColor
            prefs[KEY_ACCENT] = updated.accentId
            prefs[KEY_REDUCE] = updated.reduceAnimations
            prefs[KEY_WRAP] = updated.wrapCode
        }
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC = booleanPreferencesKey("dynamic_color")
        val KEY_ACCENT = stringPreferencesKey("accent_id")
        val KEY_REDUCE = booleanPreferencesKey("reduce_animations")
        val KEY_WRAP = booleanPreferencesKey("wrap_code")
    }
}
