package com.safir.iptv.di

import android.content.Context
import com.safir.iptv.data.backup.BackupManager
import com.safir.iptv.util.HomeScreen
import com.safir.iptv.data.local.AppDatabase
import com.safir.iptv.data.prefs.LicenseStore
import com.safir.iptv.data.prefs.ReminderStore
import com.safir.iptv.data.prefs.SettingsStore
import com.safir.iptv.data.prefs.JellyfinStore
import com.safir.iptv.data.repository.JellyfinRepository
import com.safir.iptv.data.repository.LicenseRepository
import com.safir.iptv.data.repository.EpgRepository
import com.safir.iptv.data.repository.PlaylistRepository
import com.safir.iptv.data.repository.ProfileSwitcher
import com.safir.iptv.data.repository.SourceSwitcher
import com.safir.iptv.data.repository.VodRepository

/**
 * Hand-rolled dependency container. The graph is small enough that a DI framework
 * would add build complexity without buying anything.
 */
class AppContainer(context: Context) {

    private val database = AppDatabase.get(context)

    val settings = SettingsStore(context)

    /**
     * Kept apart from [settings] on purpose: "clear the app's data" is a sentence
     * that gets said on support calls, and it must not cost somebody the licence
     * they paid for. The ticket can always be fetched from the panel again, but a
     * separate file makes it obvious what is being thrown away.
     */
    val licenseStore = LicenseStore(context)

    val licenses = LicenseRepository(context.applicationContext, licenseStore)

    /** Programmes somebody asked to be told about; see [ReminderStore]. */
    val reminders = ReminderStore(context)

    val playlistRepository = PlaylistRepository(
        database = database,
        sourceDao = database.sourceDao(),
        channelDao = database.channelDao(),
        favoriteDao = database.favoriteDao(),
        recentDao = database.recentDao(),
        settings = settings
    )

    /**
     * Der Programmführer wird erst als Datei geholt und dann ausgewertet — dafür
     * braucht er einen Platz zum Ablegen. Der Zwischenspeicher ist richtig: das
     * System darf ihn wegräumen, die Sendungen stehen danach in der Datenbank.
     */
    val epgRepository = EpgRepository(database.programDao(), context.cacheDir) {
        settings.activeSourceId.value
    }

    /**
     * Films and series. Network-backed and memory-cached rather than stored: see
     * [VodRepository] for why the catalogue does not belong in the database.
     */
    /** Jellyfin als Zusatz bei Filmen und Serien; siehe [JellyfinRepository]. */
    val jellyfinStore = JellyfinStore(context)
    val jellyfin = JellyfinRepository(jellyfinStore, settings)

    val vodRepository = VodRepository(playlistRepository, settings, jellyfin)

    /** Moving between saved accesses; see [SourceSwitcher]. */
    val sources = SourceSwitcher(playlistRepository, epgRepository, vodRepository)

    /** Zwischen den Profilen dieses Geräts wechseln; siehe [ProfileSwitcher]. */
    val profiles = ProfileSwitcher(database, settings, vodRepository)

    /** The rows on the television's home screen; see [HomeScreen]. */
    val homeScreen = HomeScreen(context.applicationContext, playlistRepository, settings)

    /** Everything of this box, onto another one; see [BackupManager]. */
    val backups = BackupManager(playlistRepository, epgRepository, settings, sources)

    init {
        settings.applyToHttp()
    }
}
