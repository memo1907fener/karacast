package com.safir.iptv.data.remote.jellyfin

import com.safir.iptv.BuildConfig
import com.safir.iptv.data.remote.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Eine Bibliothek auf dem Server: „Filme“, „Serien“, „Kinderfilme“ … */
data class JellyfinLibrary(val id: String, val name: String, val type: String)

/** Ein Film, eine Serie oder eine Folge, wie der Server sie liefert. */
data class JellyfinItem(
    val id: String,
    val name: String,
    val type: String,
    val overview: String?,
    val year: Int?,
    val rating: Double?,
    val genres: List<String>,
    val runTimeSecs: Int?,
    val createdMs: Long?,
    val hasPrimaryImage: Boolean,
    val season: Int?,
    val episode: Int?,
    val seriesName: String?,
    val trailer: String?,
    val people: List<Pair<String, String>>
)

class JellyfinAuth(val userId: String, val token: String, val serverName: String)

/**
 * Spricht mit einem Jellyfin-Server über dessen REST-Schnittstelle.
 *
 * Nur das, was Filme und Serien brauchen: anmelden, Bibliotheken, Titel,
 * Folgen, Bilder und die Adresse zum Abspielen. Abgespielt wird die Datei so,
 * wie sie auf dem Server liegt (`static=true`) — kein Umwandeln auf dem Server,
 * der Fernseher dekodiert selbst, wie bei den Filmen des IPTV-Anbieters.
 */
class JellyfinClient(
    serverUrl: String,
    private val deviceId: String,
    private val token: String = "",
    private val userId: String = ""
) {
    val baseUrl: String = normalize(serverUrl)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun authHeader(): String =
        "MediaBrowser Client=\"Karacast\", Device=\"Android TV\", DeviceId=\"$deviceId\", " +
            "Version=\"${BuildConfig.VERSION_NAME}\"" + if (token.isNotBlank()) ", Token=\"$token\"" else ""

    private fun request(path: String, query: Map<String, String> = emptyMap()): Request {
        val url = (baseUrl + path).toHttpUrl().newBuilder().apply {
            query.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        return Request.Builder()
            .url(url)
            .header("Authorization", authHeader())
            .header("X-Emby-Authorization", authHeader())
            .apply { if (token.isNotBlank()) header("X-Emby-Token", token) }
            .build()
    }

    private fun execute(request: Request): JsonElement {
        Http.client.newCall(request).execute().use { response ->
            if (response.code == 401) throw JellyfinAuthException()
            if (!response.isSuccessful) throw IOException("Jellyfin: HTTP ${response.code}")
            return json.parseToJsonElement(response.body?.string().orEmpty())
        }
    }

    /** Meldet sich an. Das Passwort geht nur hier hinaus und wird nirgends gespeichert. */
    suspend fun authenticate(user: String, password: String): JellyfinAuth = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("Username", user)
            put("Pw", password)
        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = request("/Users/AuthenticateByName").newBuilder().post(body).build()
        val root = execute(request) as? JsonObject ?: throw IOException("Jellyfin: unexpected answer")
        val accessToken = root.str("AccessToken") ?: throw IOException("Jellyfin: no token")
        val id = (root["User"] as? JsonObject)?.str("Id") ?: throw IOException("Jellyfin: no user")
        val serverName = runCatching {
            (execute(request("/System/Info/Public")) as? JsonObject)?.str("ServerName")
        }.getOrNull().orEmpty()
        JellyfinAuth(id, accessToken, serverName)
    }

    suspend fun libraries(): List<JellyfinLibrary> = withContext(Dispatchers.IO) {
        val root = execute(request("/Users/$userId/Views")) as? JsonObject
        root.items().mapNotNull { obj ->
            val id = obj.str("Id") ?: return@mapNotNull null
            JellyfinLibrary(id, obj.str("Name") ?: id, obj.str("CollectionType").orEmpty())
        }
    }

    /** Alle Filme oder Serien einer Bibliothek, alphabetisch. */
    suspend fun items(libraryId: String, type: String): List<JellyfinItem> = withContext(Dispatchers.IO) {
        val root = execute(
            request(
                "/Users/$userId/Items",
                mapOf(
                    "ParentId" to libraryId,
                    "IncludeItemTypes" to type,
                    "Recursive" to "true",
                    "SortBy" to "SortName",
                    "Fields" to LIST_FIELDS,
                    "Limit" to "10000"
                )
            )
        ) as? JsonObject
        root.items().mapNotNull { it.toItem() }
    }

    suspend fun search(term: String, type: String): List<JellyfinItem> = withContext(Dispatchers.IO) {
        val root = execute(
            request(
                "/Users/$userId/Items",
                mapOf(
                    "SearchTerm" to term,
                    "IncludeItemTypes" to type,
                    "Recursive" to "true",
                    "Fields" to LIST_FIELDS,
                    "Limit" to "200"
                )
            )
        ) as? JsonObject
        root.items().mapNotNull { it.toItem() }
    }

    suspend fun item(id: String): JellyfinItem? = withContext(Dispatchers.IO) {
        (execute(request("/Users/$userId/Items/$id", mapOf("Fields" to DETAIL_FIELDS))) as? JsonObject)?.toItem()
    }

    suspend fun episodes(seriesId: String): List<JellyfinItem> = withContext(Dispatchers.IO) {
        val root = execute(
            request(
                "/Shows/$seriesId/Episodes",
                mapOf("UserId" to userId, "Fields" to "Overview")
            )
        ) as? JsonObject
        root.items().mapNotNull { it.toItem() }
    }

    fun imageUrl(itemId: String, maxHeight: Int = 450): String =
        "$baseUrl/Items/$itemId/Images/Primary?maxHeight=$maxHeight&quality=85&api_key=$token"

    /** Die Datei, wie sie auf dem Server liegt. Der Schlüssel steht in der Adresse wie bei Xtream. */
    fun streamUrl(itemId: String): String =
        "$baseUrl/Videos/$itemId/stream?static=true&api_key=$token&DeviceId=$deviceId"

    private fun JsonObject?.items(): List<JsonObject> =
        ((this?.get("Items")) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.toItem(): JellyfinItem? {
        val id = str("Id") ?: return null
        val people = (this["People"] as? JsonArray).orEmpty().mapNotNull { element ->
            val person = element as? JsonObject ?: return@mapNotNull null
            val name = person.str("Name") ?: return@mapNotNull null
            name to person.str("Type").orEmpty()
        }
        return JellyfinItem(
            id = id,
            name = str("Name") ?: id,
            type = str("Type").orEmpty(),
            overview = str("Overview"),
            year = str("ProductionYear")?.toIntOrNull(),
            rating = str("CommunityRating")?.toDoubleOrNull(),
            genres = (this["Genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            runTimeSecs = str("RunTimeTicks")?.toLongOrNull()?.let { (it / 10_000_000L).toInt() },
            createdMs = str("DateCreated")?.let(::parseIsoMs),
            hasPrimaryImage = (this["ImageTags"] as? JsonObject)?.containsKey("Primary") == true,
            season = str("ParentIndexNumber")?.toIntOrNull(),
            episode = str("IndexNumber")?.toIntOrNull(),
            seriesName = str("SeriesName"),
            trailer = (this["RemoteTrailers"] as? JsonArray)?.firstOrNull()
                ?.let { (it as? JsonObject)?.str("Url") },
            people = people
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

    companion object {
        private const val LIST_FIELDS = "ProductionYear,CommunityRating,DateCreated,Genres,Overview"
        private const val DETAIL_FIELDS =
            "Overview,Genres,People,ProductionYear,CommunityRating,RemoteTrailers,DateCreated"

        /** „jellyfin.local:8096/“ → „http://jellyfin.local:8096“. */
        fun normalize(url: String): String {
            val trimmed = url.trim().trimEnd('/')
            if (trimmed.isEmpty()) return trimmed
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
        }

        private fun parseIsoMs(value: String): Long? = runCatching {
            // Jellyfin schreibt bis zu sieben Nachkommastellen; Instant nimmt neun.
            java.time.Instant.parse(value).toEpochMilli()
        }.getOrNull()
    }
}

/** Der Schlüssel gilt nicht mehr (abgemeldet, Passwort geändert, Gerät entfernt). */
class JellyfinAuthException : IOException("Jellyfin: not signed in")
