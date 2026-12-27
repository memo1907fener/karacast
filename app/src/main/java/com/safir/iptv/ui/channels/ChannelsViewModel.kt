package com.safir.iptv.ui.channels

import com.safir.iptv.util.isSeparatorName
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.safir.iptv.data.prefs.SettingsStore
import com.safir.iptv.data.repository.EpgRepository
import com.safir.iptv.data.repository.PlaylistRepository
import com.safir.iptv.domain.model.ALL_CATEGORY_ID
import com.safir.iptv.domain.model.Category
import com.safir.iptv.domain.model.Channel
import com.safir.iptv.domain.model.FAVORITES_CATEGORY_ID
import com.safir.iptv.domain.model.LiveLayout
import com.safir.iptv.domain.model.NowNext
import com.safir.iptv.domain.model.RECENT_CATEGORY_ID
import com.safir.iptv.ui.i18n.AppLocale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChannelsViewModel(
    private val playlists: PlaylistRepository,
    private val epg: EpgRepository,
    private val settings: SettingsStore
) : ViewModel() {

    /**
     * Set in settings when the user wants Live TV to behave like a satellite
     * receiver: straight into one fixed list, no overview of groups and favourites
     * in between. Read once — changing it mid-session would move the ground under
     * the list that is on screen.
     */
    private val directCategoryId: String? = settings.liveDirectCategoryId

    /** True while Live TV is pinned to one list, so Back leads out instead of up. */
    val directStart: Boolean = directCategoryId != null

    private val _selectedCategoryId = MutableStateFlow(
        directCategoryId ?: settings.lastCategoryId ?: ALL_CATEGORY_ID
    )
    val selectedCategoryId: StateFlow<String> = _selectedCategoryId.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /**
     * Welches Land in der Gruppenliste aufgeklappt ist: seine Kategorien stehen
     * dann eingerückt darunter. null = von selbst (das Land der gewählten
     * Kategorie), "" = keins.
     */
    private val _expandedCountry = MutableStateFlow<String?>(null)

    private val _nowNext = MutableStateFlow<Map<String, NowNext>>(emptyMap())
    val nowNext: StateFlow<Map<String, NowNext>> = _nowNext.asStateFlow()

    /**
     * Two levels, like a set-top box: the category list, and the inside of one
     * category. Kept in the ViewModel so that coming back from the player returns
     * to the category you were in rather than dumping you at the top.
     */
    private val _inCategory = MutableStateFlow(
        directCategoryId != null || settings.lastCategoryId != null
    )
    val inCategory: StateFlow<Boolean> = _inCategory.asStateFlow()

    private val _searchMode = MutableStateFlow(false)
    val searchMode: StateFlow<Boolean> = _searchMode.asStateFlow()

    /** Channel the list should scroll to and focus — set by number entry. */
    private val _focusTargetId = MutableStateFlow<String?>(null)
    val focusTargetId: StateFlow<String?> = _focusTargetId.asStateFlow()

    /** Set while a typed number matches no channel, so the overlay can say so. */
    private val _numberMiss = MutableStateFlow<String?>(null)
    val numberMiss: StateFlow<String?> = _numberMiss.asStateFlow()

    val previewEnabled: Boolean get() = settings.previewEnabled
    val previewMuted: Boolean get() = settings.previewMuted

    /** Welche Ansicht Live TV hat — siehe [SettingsStore.liveLayout]. */
    val liveLayout: LiveLayout get() = settings.liveLayout

    /** Der zuletzt laufende Kanal, damit die Vorschau beim Öffnen nicht leer ist. */
    val lastChannelId: String? get() = settings.lastChannelId

    /** Die Gruppe, aus der die Suche aufgerufen wurde — dorthin führt Zurück. */
    private var categoryBeforeSearch: String? = null

    /** Provider categories with the three virtual ones pinned to the top. */
    val categories: StateFlow<List<Category>> =
        combine(
            playlists.observeLiveCategories(),
            playlists.observeCountryChildren(),
            _expandedCountry,
            _selectedCategoryId,
            AppLocale.current
        ) { provided, children, expanded, selected, _ ->
            val t = AppLocale.strings
            // Die klassische Ansicht kennt nur eine Ebene; dort bleibt es bei den Ländern.
            val tree = settings.liveLayout != LiveLayout.CLASSIC
            val opened = when {
                !tree -> null
                expanded != null -> expanded.takeIf { it.isNotEmpty() }
                // Von selbst: das Land, in dem die gewählte Kategorie liegt.
                else -> children.entries.firstOrNull { (_, list) -> list.any { it.id == selected } }?.key
            }
            buildList {
                add(Category(FAVORITES_CATEGORY_ID, t.favorites))
                add(Category(RECENT_CATEGORY_ID, t.recentlyWatched))
                add(Category(ALL_CATEGORY_ID, t.allChannels, provided.sumOf { it.channelCount }))
                provided.forEach { category ->
                    val inside = if (tree) children[category.id].orEmpty() else emptyList()
                    if (inside.size > 1) {
                        add(category.copy(expanded = category.id == opened))
                        if (category.id == opened) addAll(inside)
                    } else {
                        add(category)
                    }
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Klappt ein Land in der Gruppenliste auf; das zuvor offene geht dabei zu. */
    fun expandCountry(id: String) {
        _expandedCountry.value = id
    }

    val channels: StateFlow<List<Channel>> =
        combine(_selectedCategoryId, _query) { categoryId, query -> categoryId to query }
            .flatMapLatest { (categoryId, query) ->
                if (query.isBlank()) {
                    playlists.observeChannels(categoryId)
                } else {
                    playlists.search(query)
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Keep now/next fresh for whatever list is on screen without hammering the DB.
        viewModelScope.launch {
            channels.collect { list -> refreshNowNext(list) }
        }
        viewModelScope.launch {
            while (true) {
                delay(60_000L)
                refreshNowNext(channels.value)
            }
        }
    }

    private suspend fun refreshNowNext(list: List<Channel>) {
        val ids = list.mapNotNull { it.epgId }.filter { it.isNotBlank() }
        _nowNext.value = if (ids.isEmpty()) emptyMap() else epg.nowNext(ids)
    }

    fun enterCategory(id: String) {
        selectCategory(id)
        _searchMode.value = false
        _inCategory.value = true
    }

    fun enterSearch() {
        if (!_searchMode.value) categoryBeforeSearch = _selectedCategoryId.value
        selectCategory(ALL_CATEGORY_ID)
        _searchMode.value = true
        _inCategory.value = true
    }

    /**
     * Back out one step. With Live TV pinned to a single list there is no category
     * level to fall back to, so leaving search returns to that list and leaving the
     * list itself is refused — the screen then closes instead.
     *
     * @return false when there is nothing left to back out of here.
     */
    fun leaveCategory(): Boolean {
        if (!_inCategory.value) return false
        val leavingSearch = _searchMode.value
        _searchMode.value = false
        _query.value = ""

        if (directCategoryId != null) {
            if (!leavingSearch) return false
            selectCategory(directCategoryId)
            return true
        }

        _inCategory.value = false
        return true
    }

    /**
     * Für die Drei-Spalten-Ansicht: dort gibt es keine Übersicht, aus der man in
     * eine Gruppe „hineingeht“ — die Kanäle stehen immer daneben. Also gilt man als
     * drinnen, und der zuletzt gesehene Kanal bekommt den Fokus wie gewohnt.
     */
    fun enterColumns() {
        _inCategory.value = true
        focusLastWatched()
    }

    /**
     * Raus aus der Suche, zurück in die Gruppe, aus der sie aufgerufen wurde.
     *
     * @return false, wenn gar keine Suche offen war.
     */
    fun leaveSearch(): Boolean {
        if (!_searchMode.value) return false
        _searchMode.value = false
        _query.value = ""
        categoryBeforeSearch?.let { selectCategory(it) }
        categoryBeforeSearch = null
        return true
    }

    fun selectCategory(id: String) {
        _selectedCategoryId.value = id
        settings.lastCategoryId = id
        if (_query.value.isNotBlank()) _query.value = ""
    }

    fun setQuery(value: String) {
        _query.value = value
    }

    /**
     * Jumps to a channel by its number. Falls back to the nearest lower number, so
     * typing 250 on a list that stops at 243 still lands somewhere sensible rather
     * than doing nothing.
     */
    fun jumpToNumber(number: Int) {
        // Trennzeilen („##### SPORT #####“) sind kein Ziel — sie haben keinen Stream.
        val list = channels.value.filterNot { isSeparatorName(it.name) }
        if (list.isEmpty()) return
        val exact = list.firstOrNull { it.number == number }
        val target = exact ?: list.lastOrNull { it.number < number } ?: list.first()
        _numberMiss.value = if (exact == null) AppLocale.strings.numberMissing(number) else null
        _focusTargetId.value = target.id
    }

    /**
     * Back from the player, the list should stand on the channel that was playing
     * last — not on the one that was clicked, because the viewer may have zapped
     * on from there, and certainly not on channel 1. The player writes every
     * channel it shows into [SettingsStore.lastChannelId], so that is the truth.
     * If that channel is not in this list (zapped by number into another one,
     * say), the list simply stays where it was.
     */
    fun focusLastWatched() {
        if (!_inCategory.value || _searchMode.value) return
        val id = settings.lastChannelId ?: return
        _focusTargetId.value = id
    }

    /** Gibt einem bestimmten Kanal den Fokus — die Liste scrollt hin und fokussiert ihn. */
    fun focusChannel(id: String) {
        _focusTargetId.value = id
    }

    fun consumeFocusTarget() {
        _focusTargetId.value = null
    }

    fun clearNumberMiss() {
        _numberMiss.value = null
    }

    fun toggleFavorite(channel: Channel) {
        viewModelScope.launch { playlists.toggleFavorite(channel.id) }
    }

    fun nowNextFor(channel: Channel): NowNext? =
        channel.epgId?.let { _nowNext.value[it] }
}
