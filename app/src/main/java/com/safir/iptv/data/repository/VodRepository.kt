package com.safir.iptv.data.repository

import com.safir.iptv.data.prefs.SettingsStore
import com.safir.iptv.data.remote.xtream.XtreamClient
import com.safir.iptv.domain.model.Category
import com.safir.iptv.domain.model.Episode
import com.safir.iptv.domain.model.Movie
import com.safir.iptv.domain.model.MovieDetail
import com.safir.iptv.domain.model.Series
import com.safir.iptv.domain.model.SeriesDetail
import com.safir.iptv.domain.model.SourceType
import android.content.ComponentCallbacks2
import android.util.LruCache
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The film and series catalogue.
 *
 * Unlike the live list this is *not* written into the database. A live playlist is
 * a few thousand rows that have to be searchable, sortable and grouped, and that
 * must be there the second the app opens; a film catalogue is tens of thousands of
 * rows that change every week and that nobody browses until they ask for them. So
 * it is fetched per category, on demand, and kept in memory for as long as the app
 * is running — the first open of a category costs a moment, every later one is
 * instant, and nothing has to be migrated when a provider reorganises its shelves.
 *
 * Only Xtream accounts have a catalogue at all. An M3U playlist is a flat list of
 * streams with no notion of a film, a season or a plot, so the screens say so
 * rather than inventing one.
 */
class VodRepository(
    private val playlists: PlaylistRepository,
    private val settings: SettingsStore,
    /** Jellyfin als zweite Quelle für Filme und Serien, wenn eingeschaltet. */
    private val jellyfin: JellyfinRepository
) {

    private val lock = Mutex()
    private var client: XtreamClient? = null
    private var clientKey: String? = null

    private val movieCategoryCache = mutableListOf<Category>()
    private val seriesCategoryCache = mutableListOf<Category>()

    /*
     * Kept, but not without end. On a box with 1 GB of RAM an evening of browsing
     * used to pile up every category and every detail page ever opened until the
     * app was killed. Now the most recently used stay — measured in titles, since a
     * category of 30 and one of 3,000 are not the same weight — and the rest goes.
     */
    private val moviesByCategory = itemCache<List<Movie>>()
    private val seriesByCategory = itemCache<List<Series>>()
    private val movieDetails = LruCache<Int, MovieDetail>(DETAIL_LIMIT)
    private val seriesDetails = LruCache<Int, SeriesDetail>(DETAIL_LIMIT)

    /**
     * The whole catalogue, fetched once the first time somebody searches.
     *
     * `player_api.php` has no search of its own, so the only honest way to answer
     * "where is that film" is to hold the list and filter it here. Asking for every
     * category one by one would be fifty requests; asking without a category is one,
     * and after it the search is instant for the rest of the evening.
     */
    @Volatile private var allMovies: List<Movie>? = null
    @Volatile private var allSeries: List<Series>? = null

    /** False for M3U sources and when nothing is set up at all. */
    suspend fun isSupported(): Boolean = hasXtream() || jellyfin.active

    private suspend fun hasXtream(): Boolean = playlists.currentSource()?.type == SourceType.XTREAM

    /** Jellyfin-Kategorien hängen hinten an; fällt der Server aus, fehlen nur sie. */
    private suspend fun jellyfinOrEmpty(block: suspend () -> List<Category>): List<Category> =
        runCatching { block() }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- films

    suspend fun movieCategories(): List<Category> {
        if (movieCategoryCache.isNotEmpty()) return movieCategoryCache.toList()
        val fromProvider = if (hasXtream()) {
            requireClient().vodCategories()
                .filterNot { settings.isBlocked(it.id, it.name) }
                .map { Category(it.id, it.name) }
        } else {
            emptyList()
        }
        val fetched = (fromProvider + jellyfinOrEmpty { jellyfin.movieCategories() })
            .distinctBy { it.id }
        movieCategoryCache.clear()
        movieCategoryCache.addAll(fetched)
        return fetched
    }

    /*
     * Everything that leaves this class is deduplicated by id.
     *
     * Providers repeat titles — the same film filed under "Action" and under "Neu",
     * the same stream id listed twice in one category. A list drawn with ids as its
     * keys throws the moment two of them match, which on a television is not a
     * warning in a log but the app disappearing mid-scroll.
     */
    suspend fun movies(categoryId: String): List<Movie> {
        if (categoryId.startsWith(JELLYFIN_PREFIX)) return jellyfin.movies(categoryId)
        moviesByCategory.get(categoryId)?.let { return it }
        val api = requireClient()
        val fetched = api.vodStreams(categoryId).distinctBy { it.streamId }.map { vod ->
            Movie(
                id = vod.streamId,
                name = vod.name,
                posterUrl = vod.cover,
                categoryId = vod.categoryId,
                rating = vod.rating,
                streamUrl = api.vodUrl(vod.streamId, vod.extension),
                addedMs = vod.addedMs
            )
        }
        moviesByCategory.put(categoryId, fetched)
        return fetched
    }

    /**
     * Films whose title contains [query].
     *
     * The first call pays for the whole catalogue; every one after it is a filter
     * over memory. Locked categories never enter the list, so the child lock holds
     * here exactly as it does in the sidebar.
     */
    suspend fun searchMovies(query: String): List<Movie> {
        val needle = query.trim()
        if (needle.length < 2) return emptyList()
        val fromProvider = if (hasXtream()) {
            val all = allMovies ?: loadAllMovies().also { allMovies = it }
            // ignoreCase rather than lowercase(): no copy of 50,000 titles per keystroke.
            all.asSequence().filter { it.name.contains(needle, ignoreCase = true) }
                .take(SEARCH_LIMIT).toList()
        } else {
            emptyList()
        }
        return (jellyfin.searchMovies(needle) + fromProvider).distinctBy { it.id }
    }

    suspend fun searchSeries(query: String): List<Series> {
        val needle = query.trim()
        if (needle.length < 2) return emptyList()
        val fromProvider = if (hasXtream()) {
            val all = allSeries ?: loadAllSeries().also { allSeries = it }
            all.asSequence().filter { it.name.contains(needle, ignoreCase = true) }
                .take(SEARCH_LIMIT).toList()
        } else {
            emptyList()
        }
        return (jellyfin.searchSeries(needle) + fromProvider).distinctBy { it.id }
    }

    private suspend fun loadAllMovies(): List<Movie> {
        val api = requireClient()
        val blocked = blockedMovieCategoryIds()
        return api.vodStreams(null)
            .filterNot { it.categoryId in blocked }
            .distinctBy { it.streamId }
            .map { vod ->
                Movie(
                    id = vod.streamId,
                    name = vod.name,
                    posterUrl = vod.cover,
                    categoryId = vod.categoryId,
                    rating = vod.rating,
                    streamUrl = api.vodUrl(vod.streamId, vod.extension),
                    addedMs = vod.addedMs
                )
            }
    }

    private suspend fun loadAllSeries(): List<Series> {
        val blocked = blockedSeriesCategoryIds()
        return requireClient().series(null)
            .filterNot { it.categoryId in blocked }
            .distinctBy { it.seriesId }
            // Only what a search hit shows. Plot and cast of 20,000 series are tens
            // of MB, and the detail page asks the panel for them anyway.
            .map { it.toDomain().copy(plot = null, cast = null, director = null) }
    }

    /** Category ids the lock takes out, resolved once against the provider's names. */
    private suspend fun blockedMovieCategoryIds(): Set<String> =
        runCatching {
            requireClient().vodCategories()
                .filter { settings.isBlocked(it.id, it.name) }
                .map { it.id }
                .toSet()
        }.getOrDefault(emptySet())

    private suspend fun blockedSeriesCategoryIds(): Set<String> =
        runCatching {
            requireClient().seriesCategories()
                .filter { settings.isBlocked(it.id, it.name) }
                .map { it.id }
                .toSet()
        }.getOrDefault(emptySet())

    /**
     * The plot, the cast, the running time. Asked for only when a film is actually
     * opened — a category of four hundred films would otherwise be four hundred
     * requests for text nobody reads.
     */
    suspend fun movieDetail(movieId: Int): MovieDetail {
        movieDetails.get(movieId)?.let { return it }
        if (jellyfin.owns(movieId)) {
            return jellyfin.movieDetail(movieId).also { movieDetails.put(movieId, it) }
        }
        val info = requireClient().vodInfo(movieId)
        val detail = MovieDetail(
            plot = info?.plot,
            cast = info?.cast,
            director = info?.director,
            genre = info?.genre,
            released = info?.releaseDate,
            durationSecs = info?.durationSecs,
            rating = info?.rating,
            posterUrl = info?.cover,
            trailer = info?.trailer
        )
        movieDetails.put(movieId, detail)
        return detail
    }

    // --------------------------------------------------------------- series

    suspend fun seriesCategories(): List<Category> {
        if (seriesCategoryCache.isNotEmpty()) return seriesCategoryCache.toList()
        val fromProvider = if (hasXtream()) {
            requireClient().seriesCategories()
                .filterNot { settings.isBlocked(it.id, it.name) }
                .map { Category(it.id, it.name) }
        } else {
            emptyList()
        }
        val fetched = (fromProvider + jellyfinOrEmpty { jellyfin.seriesCategories() })
            .distinctBy { it.id }
        seriesCategoryCache.clear()
        seriesCategoryCache.addAll(fetched)
        return fetched
    }

    suspend fun series(categoryId: String): List<Series> {
        if (categoryId.startsWith(JELLYFIN_PREFIX)) return jellyfin.series(categoryId)
        seriesByCategory.get(categoryId)?.let { return it }
        val fetched = requireClient().series(categoryId)
            .distinctBy { it.seriesId }
            .map { it.toDomain() }
        seriesByCategory.put(categoryId, fetched)
        return fetched
    }

    suspend fun seriesDetail(seriesId: Int): SeriesDetail {
        seriesDetails.get(seriesId)?.let { return it }
        if (jellyfin.owns(seriesId)) {
            return jellyfin.seriesDetail(seriesId).also { seriesDetails.put(seriesId, it) }
        }
        val api = requireClient()
        val (info, rawEpisodes) = api.seriesInfo(seriesId)
        val known = seriesByCategory.snapshot().values.asSequence().flatten()
            .firstOrNull { it.id == seriesId }
            ?: allSeries?.firstOrNull { it.id == seriesId }
        val series = info?.toDomain()?.let { fetched ->
            // The listing usually carries a better cover and name than the detail
            // call, so what is already on screen wins where it has something.
            fetched.copy(
                name = known?.name?.takeIf { it.isNotBlank() } ?: fetched.name,
                posterUrl = known?.posterUrl ?: fetched.posterUrl,
                categoryId = known?.categoryId ?: fetched.categoryId,
                addedMs = known?.addedMs ?: fetched.addedMs,
                trailer = fetched.trailer ?: known?.trailer
            )
        } ?: known ?: Series(seriesId, "", null, "")

        val episodes = rawEpisodes.map { episode ->
            Episode(
                id = episode.id,
                title = episode.title,
                season = episode.season,
                number = episode.number,
                plot = episode.plot,
                durationSecs = episode.durationSecs,
                imageUrl = episode.image ?: series.posterUrl,
                streamUrl = api.episodeUrl(episode.id, episode.extension)
            )
        }
        val detail = SeriesDetail(series, episodes)
        seriesDetails.put(seriesId, detail)
        return detail
    }

    // --------------------------------------------------------------- shared

    /** Called after a re-sync or a change of credentials: the shelves may have moved. */
    suspend fun clearCache() = lock.withLock {
        jellyfin.clearCache()
        client = null
        clientKey = null
        movieCategoryCache.clear()
        seriesCategoryCache.clear()
        dropCatalogue()
    }

    /**
     * Android saying memory is getting short. The search catalogue is by far the
     * biggest thing held and the cheapest to fetch again, so it goes first; when it
     * gets serious, everything goes. Not taking the lock: this comes from the main
     * thread, and the caches are safe to clear from anywhere.
     */
    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            allMovies = null
            allSeries = null
            movieDetails.evictAll()
            seriesDetails.evictAll()
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) dropCatalogue()
    }

    private fun dropCatalogue() {
        movieCategoryCache.clear()
        seriesCategoryCache.clear()
        moviesByCategory.evictAll()
        seriesByCategory.evictAll()
        movieDetails.evictAll()
        seriesDetails.evictAll()
        allMovies = null
        allSeries = null
    }

    private companion object {
        /** More than this on a television is a wall of posters, not an answer. */
        const val SEARCH_LIMIT = 200

        /** Titles across all cached categories; a handful of shelves' worth. */
        const val CATEGORY_TITLES = 8_000
        const val DETAIL_LIMIT = 40

        fun <V : List<*>> itemCache() = object : LruCache<String, V>(CATEGORY_TITLES) {
            override fun sizeOf(key: String, value: V) = value.size.coerceAtLeast(1)
        }
    }

    private suspend fun requireClient(): XtreamClient = lock.withLock {
        val source = playlists.currentSource()
            ?: throw IllegalStateException("No source configured")
        require(source.type == SourceType.XTREAM) { "Catalogue needs an Xtream account" }
        val key = "${source.url}|${source.username}"
        val existing = client
        if (existing != null && clientKey == key) return@withLock existing
        XtreamClient(source.url, source.username, source.password).also {
            client = it
            clientKey = key
        }
    }
}

private fun com.safir.iptv.data.remote.xtream.XtreamSeries.toDomain() = Series(
    id = seriesId,
    name = name,
    posterUrl = cover,
    categoryId = categoryId,
    plot = plot,
    genre = genre,
    rating = rating,
    released = releaseDate,
    cast = cast,
    director = director,
    addedMs = addedMs,
    trailer = trailer
)
