package au.com.shiftyjelly.pocketcasts.repositories.images

import au.com.shiftyjelly.pocketcasts.models.db.AppDatabase
import au.com.shiftyjelly.pocketcasts.models.entity.Podcast
import au.com.shiftyjelly.pocketcasts.repositories.podcast.EpisodeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves a podcast cover from data that is available without the Pocket Casts artwork CDN.
 *
 * The stock app relies on static.pocketcasts.com for every subscribed podcast. On networks where
 * that host is unreachable the grid stays blank even though the RSS feed itself is reachable.
 * Feed artwork is therefore recovered in this order:
 *
 * 1. thumbnailUrl already stored on the podcast (user episode / previously resolved feed image)
 * 2. imageUrl on the newest episode, populated by ShowNotesProcessor
 * 3. channel artwork parsed from the podcast's RSS feed (itunes:image or image/url)
 *
 * A successful result is persisted into podcasts.thumbnail_url, which is a pre-existing column,
 * so the fix needs no database migration and every existing image call site benefits from it.
 */
@Singleton
class FeedArtworkResolver @Inject constructor(
    private val episodeManager: EpisodeManager,
    private val appDatabase: AppDatabase,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    // A null value is cached too: do not hammer feeds that have no artwork.
    private val memoryCache = ConcurrentHashMap<String, String?>()
    private val fetchPermits = Semaphore(4)

    suspend fun resolve(podcast: Podcast): String? {
        podcast.thumbnailUrl?.takeIf({ value -> value.isNotBlank() })?.let { return it }
        if (podcast.uuid == Podcast.userPodcast.uuid) return null

        val cached = memoryCache[podcast.uuid]
        if (cached != null || memoryCache.containsKey(podcast.uuid)) return cached

        return withContext(Dispatchers.IO) {
            fetchPermits.withPermit {
                // Another caller may have resolved it while we waited for a permit.
                val cachedWhileWaiting = memoryCache[podcast.uuid]
                if (cachedWhileWaiting != null || memoryCache.containsKey(podcast.uuid)) {
                    cachedWhileWaiting
                } else {
                    // Prefer the channel artwork from the RSS feed: an episode image from
                    // show notes is often episode-specific. Fall back to it when the feed
                    // cannot be fetched or has no channel image.
                    val feedImage = podcast.podcastUrl
                        ?.takeIf({ value -> value.isNotBlank() })
                        ?.let(::fetchFromFeed)

                    val artworkUrl = feedImage ?: episodeManager
                        .findEpisodesByPodcastOrderedByPublishDate(podcast)
                        .firstNotNullOfOrNull { it.imageUrl?.takeIf({ value -> value.isNotBlank() }) }

                    memoryCache[podcast.uuid] = artworkUrl

                    if (artworkUrl != null) {
                        runCatching {
                            appDatabase.podcastDao().updateThumbnailUrl(podcast.uuid, artworkUrl)
                        }
                    }
                    artworkUrl
                }
            }
        }
    }

    private fun fetchFromFeed(feedUrl: String): String? {
        val url = feedUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "NSReader/1.0 (Pocket Casts compatible)")
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val xml = response.body?.string().orEmpty()
                if (xml.isBlank()) return null
                parseArtworkUrl(xml, url)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseArtworkUrl(xml: String, feedUrl: String): String? {
        val itunesMatch = ITUNES_IMAGE_REGEX.find(xml)
            ?.groupValues
            ?.getOrNull(2)
            ?.let { resolveUrl(it, feedUrl) }
        if (!itunesMatch.isNullOrBlank()) return itunesMatch

        val imageBlock = IMAGE_BLOCK_REGEX.find(xml)?.groupValues?.getOrNull(1).orEmpty()
        return IMAGE_URL_REGEX.find(imageBlock)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { resolveUrl(it, feedUrl) }
            ?.takeIf({ value -> value.isNotBlank() })
    }

    private fun resolveUrl(raw: String, baseUrl: String): String? = try {
        val decoded = raw.trim().replace("&amp;", "&")
        if (decoded.isEmpty()) {
            null
        } else {
            val uri = URI(decoded)
            if (uri.isAbsolute) uri.toString() else URI(baseUrl).resolve(uri).toString()
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        val ITUNES_IMAGE_REGEX = Regex(
            """<itunes:image[^>]*\bhref\s*=\s*(['"])(.*?)\1""",
            RegexOption.IGNORE_CASE,
        )
        val IMAGE_BLOCK_REGEX = Regex(
            """<image\b[^>]*>(.*?)</image>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val IMAGE_URL_REGEX = Regex(
            """<url\b[^>]*>(.*?)</url>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
    }
}
