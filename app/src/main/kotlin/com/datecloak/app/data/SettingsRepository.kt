package com.datecloak.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.datecloak.engine.model.ApplyOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val accentPreset: String = "indigo_veil",
    val customSeed: Long? = null,
    val allowC2paEdit: Boolean = false,
    val keepBackup: Boolean = false,
    val keepInode: Boolean = false,
    val refreshMediaStore: Boolean = true,
) {
    fun applyOptions(): ApplyOptions = ApplyOptions(
        setFsTimes = true,
        setEmbedded = true,
        refreshMediaStore = refreshMediaStore,
        keepInode = keepInode,
        allowC2paEdit = allowC2paEdit,
        keepBackup = keepBackup,
    )
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "datecloak_settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val theme = stringPreferencesKey("theme_mode")
        val dynamic = booleanPreferencesKey("material_you_enabled")
        val preset = stringPreferencesKey("accent_preset")
        val seed = longPreferencesKey("custom_seed")
        val allowC2pa = booleanPreferencesKey("allow_c2pa")
        val keepBackup = booleanPreferencesKey("keep_backup")
        val keepInode = booleanPreferencesKey("keep_inode")
        val refresh = booleanPreferencesKey("refresh_media_store")
    }

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { p ->
        AppSettings(
            themeMode = try { ThemeMode.valueOf(p[Keys.theme] ?: "SYSTEM") } catch (_: Exception) { ThemeMode.SYSTEM },
            dynamicColor = p[Keys.dynamic] ?: true,
            accentPreset = p[Keys.preset] ?: "indigo_veil",
            customSeed = p[Keys.seed],
            allowC2paEdit = p[Keys.allowC2pa] ?: false,
            keepBackup = p[Keys.keepBackup] ?: false,
            keepInode = p[Keys.keepInode] ?: false,
            refreshMediaStore = p[Keys.refresh] ?: true,
        )
    }

    suspend fun snapshot(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        val current = snapshot()
        val next = transform(current)
        context.settingsDataStore.edit { p ->
            p[Keys.theme] = next.themeMode.name
            p[Keys.dynamic] = next.dynamicColor
            p[Keys.preset] = next.accentPreset
            if (next.customSeed != null) p[Keys.seed] = next.customSeed else p.remove(Keys.seed)
            p[Keys.allowC2pa] = next.allowC2paEdit
            p[Keys.keepBackup] = next.keepBackup
            p[Keys.keepInode] = next.keepInode
            p[Keys.refresh] = next.refreshMediaStore
        }
    }
}
