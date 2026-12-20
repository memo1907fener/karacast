package com.safir.iptv.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Die Jellyfin-Anbindung: Server, Anmeldung, an oder aus.
 *
 * Eigene Datei statt der allgemeinen Einstellungen, weil hier ein Zugangsschlüssel
 * liegt und weil Jellyfin ein Zusatz ist, der mit den IPTV-Zugängen nichts zu tun
 * hat. Das Passwort wird nie gespeichert — nur der Schlüssel, den der Server bei
 * der Anmeldung ausgibt. Wer sich abmeldet, löscht ihn.
 */
class JellyfinStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("jellyfin", Context.MODE_PRIVATE)

    data class Config(
        val enabled: Boolean = false,
        val serverUrl: String = "",
        val userName: String = "",
        val userId: String = "",
        val token: String = "",
        val serverName: String = ""
    ) {
        /** An und angemeldet — erst dann erscheint Jellyfin bei Filmen und Serien. */
        val active: Boolean get() = enabled && serverUrl.isNotBlank() && token.isNotBlank() && userId.isNotBlank()
    }

    private val _config = MutableStateFlow(read())
    val config: StateFlow<Config> = _config.asStateFlow()

    /** Jedes Gerät meldet sich mit einer festen Kennung an; Jellyfin zeigt sie unter „Geräte“. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also { id ->
            prefs.edit { putString(KEY_DEVICE, id) }
        }

    fun setEnabled(value: Boolean) = write(_config.value.copy(enabled = value))

    fun signedIn(serverUrl: String, userName: String, userId: String, token: String, serverName: String) =
        write(
            _config.value.copy(
                enabled = true,
                serverUrl = serverUrl,
                userName = userName,
                userId = userId,
                token = token,
                serverName = serverName
            )
        )

    fun signOut() = write(_config.value.copy(userId = "", token = "", serverName = ""))

    /** Serien-Kennungen: Jellyfin nutzt Text, die App Zahlen. Gemerkt, damit Favoriten nach einem Neustart noch aufgehen. */
    fun rememberSeries(ids: Map<Int, String>) {
        if (ids.isEmpty()) return
        prefs.edit { ids.forEach { (number, guid) -> putString(KEY_SERIES + number, guid) } }
    }

    fun seriesGuid(number: Int): String? = prefs.getString(KEY_SERIES + number, null)

    private fun write(value: Config) {
        prefs.edit {
            putBoolean(KEY_ENABLED, value.enabled)
            putString(KEY_URL, value.serverUrl)
            putString(KEY_USER, value.userName)
            putString(KEY_USER_ID, value.userId)
            putString(KEY_TOKEN, value.token)
            putString(KEY_SERVER_NAME, value.serverName)
        }
        _config.value = value
    }

    private fun read() = Config(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
        userName = prefs.getString(KEY_USER, "").orEmpty(),
        userId = prefs.getString(KEY_USER_ID, "").orEmpty(),
        token = prefs.getString(KEY_TOKEN, "").orEmpty(),
        serverName = prefs.getString(KEY_SERVER_NAME, "").orEmpty()
    )

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_URL = "server_url"
        const val KEY_USER = "user_name"
        const val KEY_USER_ID = "user_id"
        const val KEY_TOKEN = "token"
        const val KEY_SERVER_NAME = "server_name"
        const val KEY_DEVICE = "device_id"
        const val KEY_SERIES = "series_"
    }
}
