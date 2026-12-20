package com.safir.iptv.data.repository

import com.safir.iptv.data.prefs.JellyfinStore
import com.safir.iptv.data.prefs.SettingsStore
import com.safir.iptv.data.remote.jellyfin.JellyfinClient
import com.safir.iptv.data.remote.jellyfin.JellyfinItem
import com.safir.iptv.domain.model.Category
import com.safir.iptv.domain.model.Episode
import com.safir.iptv.domain.model.Movie
import com.safir.iptv.domain.model.MovieDetail
import com.safir.iptv.domain.model.Series
import com.safir.iptv.domain.model.SeriesDetail
import java.util.concurrent.ConcurrentHashMap

/** Kategorien aus Jellyfin tragen dieses Präfix: „jf:<Bibliothek>“. */
const val JELLYFIN_PREFIX = "jf:"

/**
 * Jellyfin als zweite Quelle für Filme und Serien.
 *
 * Jede Bibliothek des Servers erscheint als eigene Kategorie neben denen des
 * IPTV-Anbieters („Jellyfin · Filme“). Darüber hinaus verhält sich alles wie
 * gewohnt: Cover, Vorschau, Sortieren, Merken, Weiterschauen.
 *
 * Jellyfin vergibt Text-Kennungen, die App rechnet mit Zahlen. Jellyfin-Titel
 * bekommen deshalb eine **negative** Zahl, abgeleitet aus ihrer Kennung — so
 * kommen sie den Nummern des IPTV-Anbieters nie in die Quere, und dieselbe
 * Serie hat bei jedem Start dieselbe Zahl.
 */
class JellyfinRepository(
    private val store: JellyfinStore,
    private val settings: SettingsStore
) {
    private val guids = ConcurrentHashMap<Int, String>()
    private val movieCache = ConcurrentHashMap<String, List<Movie>>()
    private val seriesCache = ConcurrentHashMap<String, List<Series>>()
    private var libraries: List<com.safir.iptv.data.remote.jellyfin.JellyfinLibrary>? = null

    val active: Boolean get() = store.config.value.active

    fun owns(id: Int): Boolean = id < 0

    private fun client(): JellyfinClient {
        val config = store.config.value
        return JellyfinClient(config.serverUrl, store.deviceId, config.token, config.userId)
    }

    fun clearCache() {
        movieCache.clear()
        seriesCache.clear()
        libraries = null
    }

    private suspend fun libraries() = libraries ?: client().libraries().also { libraries = it }

    suspend fun movieCategories(): List<Category> = categories("movies")

    suspend fun seriesCategories(): List<Category> = categories("tvshows")

    private suspend fun categories(type: String): List<Category> {
        if (!active) return emptyList()
        return libraries()
            .filter { it.type == type || (it.type.isBlank() && type == "movies") }
            .map { Category(JELLYFIN_PREFIX + it.id, "Jellyfin · " + it.name) }
            .filterNot { settings.isBlocked(it.id, it.name) }
    }

    suspend fun movies(categoryId: String): List<Movie> {
        movieCache[categoryId]?.let { return it }
        val api = client()
        val list = api.items(categoryId.removePrefix(JELLYFIN_PREFIX), "Movie")
            .map { it.toMovie(api, categoryId) }
            .distinctBy { it.id }
        movieCache[categoryId] = list
        return list
    }

    suspend fun series(categoryId: String): List<Series> {
        seriesCache[categoryId]?.let { return it }
        val api = client()
        val list = api.items(categoryId.removePrefix(JELLYFIN_PREFIX), "Series")
            .map { it.toSeries(api, categoryId) }
            .distinctBy { it.id }
        store.rememberSeries(list.associate { it.id to guids.getValue(it.id) })
        seriesCache[categoryId] = list
        return list
    }

    suspend fun searchMovies(term: String): List<Movie> {
        if (!active) return emptyList()
        val api = client()
        return runCatching { api.search(term, "Movie").map { it.toMovie(api, JELLYFIN_PREFIX + "search") } }
            .getOrDefault(emptyList())
    }

    suspend fun searchSeries(term: String): List<Series> {
        if (!active) return emptyList()
        val api = client()
        return runCatching {
            api.search(term, "Series").map { it.toSeries(api, JELLYFIN_PREFIX + "search") }
                .also { found -> store.rememberSeries(found.associate { it.id to guids.getValue(it.id) }) }
        }.getOrDefault(emptyList())
    }

    suspend fun movieDetail(movieId: Int): MovieDetail {
        val guid = guids[movieId] ?: return MovieDetail()
        val api = client()
        val item = api.item(guid) ?: return MovieDetail()
        return MovieDetail(
            plot = item.overview,
            cast = item.people.filter { it.second == "Actor" }.take(8).joinToString(", ") { it.first }
                .ifBlank { null },
            director = item.people.firstOrNull { it.second == "Director" }?.first,
            genre = item.genres.take(3).joinToString(", ").ifBlank { null },
            released = item.year?.toString(),
            durationSecs = item.runTimeSecs,
            rating = item.rating?.let { "%.1f".format(it) },
            posterUrl = if (item.hasPrimaryImage) api.imageUrl(item.id, 600) else null,
            trailer = item.trailer
        )
    }

    suspend fun seriesDetail(seriesId: Int): SeriesDetail {
        val guid = guids[seriesId] ?: store.seriesGuid(seriesId)?.also { guids[seriesId] = it }
            ?: return SeriesDetail(Series(seriesId, "", null, ""), emptyList())
        val api = client()
        val item = api.item(guid)
        val series = item?.toSeries(api, "") ?: Series(seriesId, "", null, "")
        val episodes = api.episodes(guid).map { episode ->
            Episode(
                id = episode.id,
                title = episode.name,
                season = episode.season ?: 1,
                number = episode.episode ?: 0,
                plot = episode.overview,
                durationSecs = episode.runTimeSecs,
                imageUrl = if (episode.hasPrimaryImage) api.imageUrl(episode.id, 300) else series.posterUrl,
                streamUrl = api.streamUrl(episode.id)
            )
        }
        return SeriesDetail(series, episodes)
    }

    // ------------------------------------------------------------- mapping

    private fun numberFor(guid: String): Int {
        val number = -1 - (guid.hashCode() and 0x3FFFFFFF)
        guids[number] = guid
        return number
    }

    private fun JellyfinItem.toMovie(api: JellyfinClient, categoryId: String) = Movie(
        id = numberFor(id),
        // Das Jahr in den Namen, wie es die meisten IPTV-Anbieter auch tun —
        // so findet „Jahr“ beim Sortieren auch Jellyfin-Filme.
        name = year?.let { "$name ($it)" } ?: name,
        posterUrl = if (hasPrimaryImage) api.imageUrl(id) else null,
        categoryId = categoryId,
        rating = rating?.let { "%.1f".format(it) },
        streamUrl = api.streamUrl(id),
        addedMs = createdMs
    )

    private fun JellyfinItem.toSeries(api: JellyfinClient, categoryId: String) = Series(
        id = numberFor(id),
        name = name,
        posterUrl = if (hasPrimaryImage) api.imageUrl(id) else null,
        categoryId = categoryId,
        plot = overview,
        genre = genres.take(3).joinToString(", ").ifBlank { null },
        rating = rating?.let { "%.1f".format(it) },
        released = year?.toString(),
        cast = people.filter { it.second == "Actor" }.take(8).joinToString(", ") { it.first }.ifBlank { null },
        director = people.firstOrNull { it.second == "Director" }?.first,
        addedMs = createdMs,
        trailer = trailer
    )
}
