package au.com.shiftyjelly.pocketcasts.repositories.images

import android.content.Context
import android.widget.ImageView
import androidx.annotation.DrawableRes
import au.com.shiftyjelly.pocketcasts.models.entity.BaseEpisode
import au.com.shiftyjelly.pocketcasts.models.entity.userEpisodePlaceholderArtworkUrl
import au.com.shiftyjelly.pocketcasts.repositories.playback.EpisodeFileMetadata
import au.com.shiftyjelly.pocketcasts.utils.Util
import au.com.shiftyjelly.pocketcasts.utils.extensions.dpToPx
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.error
import coil3.request.placeholder
import coil3.request.target
import coil3.request.transformations
import coil3.transform.RoundedCornersTransformation
import coil3.transform.Transformation
import java.io.File
import au.com.shiftyjelly.pocketcasts.images.R as IR
import au.com.shiftyjelly.pocketcasts.models.entity.Podcast as PodcastEntity
import au.com.shiftyjelly.pocketcasts.models.entity.PodcastEpisode as PodcastEpisodeEntity
import au.com.shiftyjelly.pocketcasts.models.entity.UserEpisode as UserEpisodeEntity

data class PocketCastsImageRequestFactory(
    val context: Context,
    private val isDarkTheme: Boolean = false,
    private val cornerRadius: Int = 0,
    private val size: Int? = null,
    private val placeholderType: PlaceholderType = PlaceholderType.Large,
    private val transformations: List<Transformation> = emptyList(),
    private val showErrorPlaceholder: Boolean = true,
) {
    private val actualCornerRadius = cornerRadius.dpToPx(context)
    private val actualSize = size?.dpToPx(context)?.takeIf { it > 0 }

    fun smallSize() = copy(size = 128)

    fun createForPodcast(
        podcastUuid: String?,
        artworkUrl: String? = null,
        fallbackUrls: List<String> = emptyList(),
        onSuccess: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ) = create(RequestType.Podcast(podcastUuid, artworkUrl, fallbackUrls), onSuccess, onError)

    fun createForFileOrUrl(
        filePathOrUrl: String,
        onSuccess: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ) = create(RequestType.FileOrUrl(filePathOrUrl), onSuccess, onError)

    fun create(
        podcast: PodcastEntity,
        onSuccess: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ) = create(RequestType.Podcast(podcast.uuid, podcast.thumbnailUrl), onSuccess, onError)

    fun create(
        episode: BaseEpisode,
        useEpisodeArtwork: Boolean,
        onSuccess: () -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ) = when (episode) {
        is PodcastEpisodeEntity -> create(RequestType.PodcastEpisode(episode, useEpisodeArtwork), onSuccess, onError)
        is UserEpisodeEntity -> create(RequestType.UserEpisode(episode, useEpisodeArtwork), onSuccess, onError)
    }

    private fun create(
        type: RequestType,
        onSuccess: () -> Unit,
        onError: (Throwable) -> Unit,
    ) = ImageRequest.Builder(context)
        .data(type.data(context))
        .let { if (placeholderType == PlaceholderType.None) it else it.placeholder(placeholderId) }
        .let { if (showErrorPlaceholder) it.error(if (isDarkTheme) IR.drawable.defaultartwork_dark else IR.drawable.defaultartwork) else it }
        .transformations(
            buildList {
                add(RoundedCornersTransformation(actualCornerRadius.toFloat()))
                addAll(transformations)
            },
        )
        .let { if (actualSize != null) it.size(actualSize) else it }
        .listener(type.listener(context, onSuccess, onError))
        .build()

    @get:DrawableRes private val placeholderId
        get() = when (placeholderType) {
            PlaceholderType.None -> 0
            PlaceholderType.Large, PlaceholderType.Small -> if (isDarkTheme) IR.drawable.defaultartwork_dark else IR.drawable.defaultartwork
        }

    private fun RequestType.data(context: Context): Any = when (this) {
        is RequestType.Podcast -> data(context).firstOrNull() ?: placeholderId
        is RequestType.PodcastEpisode -> data(context)
        is RequestType.UserEpisode -> data()
        is RequestType.FileOrUrl -> filePathOrUrl
    }

    /**
     * NSReader: the static CDN is only the last resort. It is frequently unreachable on the user's
     * network while the feed artwork URL is still reachable, so try the RSS/episode URL first and
     * retry with the CDN only when that fails.
     */
    private fun RequestType.Podcast.urls(context: Context): List<String> = buildList {
        artworkUrl?.takeIf { it.isNotBlank() }?.let(::add)
        fallbackUrls.forEach { url ->
            if (url.isNotBlank() && url !in this) add(url)
        }
        podcastUuid?.let { uuid ->
            val cdnUrl = podcastArtworkUrl(context, uuid)
            if (cdnUrl !in this) add(cdnUrl)
        }
    }

    private fun RequestType.Podcast.data(context: Context): List<String> = urls(context)

    private fun RequestType.PodcastEpisode.data(context: Context) = if (useEpisodeArtwork) {
        episode.imageUrl ?: EpisodeFileMetadata.artworkCacheFile(context, episode.uuid).takeIf(File::exists) ?: episode.podcastArtworkUrl(context)
    } else {
        episode.podcastArtworkUrl(context)
    }

    private fun RequestType.UserEpisode.data() = if (useEpisodeArtwork) {
        EpisodeFileMetadata.artworkCacheFile(context, episode.uuid).takeIf(File::exists) ?: episode.artworkUrl()
    } else {
        episode.artworkUrl()
    }

    private fun PodcastEpisodeEntity.podcastArtworkUrl(context: Context) = podcastArtworkUrl(context, podcastUuid)

    private fun UserEpisodeEntity.artworkUrl(): String {
        val tintColorIndex = tintColorIndex
        val artworkUrl = artworkUrl
        return if (tintColorIndex == 0 && artworkUrl != null) {
            artworkUrl
        } else {
            val urlSize = when {
                actualSize == null -> 960
                actualSize > 280 -> 960
                else -> 280
            }
            userEpisodePlaceholderArtworkUrl(tintColorIndex, isDarkTheme = isDarkTheme, size = urlSize)
        }
    }

    private fun podcastArtworkUrl(context: Context, podcastUuid: String): String {
        return PodcastImage.getArtworkUrl(size = actualSize, uuid = podcastUuid, isWearOS = Util.isWearOs(context))
    }

    private fun RequestType.listener(
        context: Context,
        onSuccess: () -> Unit,
        onError: (Throwable) -> Unit,
    ): ImageRequest.Listener = when (this) {
        is RequestType.PodcastEpisode -> RetryWithUrlsListener(
            urls = listOf(episode.podcastArtworkUrl(context)),
            onSuccess = onSuccess,
            onError = onError,
        )

        is RequestType.Podcast -> RetryWithUrlsListener(
            urls = urls(context).drop(1),
            onSuccess = onSuccess,
            onError = onError,
        )

        else -> object : ImageRequest.Listener {
            override fun onSuccess(request: ImageRequest, result: SuccessResult) = onSuccess()
            override fun onError(request: ImageRequest, result: ErrorResult) = onError(result.throwable)
        }
    }

    enum class PlaceholderType {
        None,
        Small,
        Large,
    }
}

fun ImageRequest.loadInto(view: ImageView) = context.imageLoader.enqueue(newBuilder().target(view).build())

private sealed interface RequestType {
    data class Podcast(
        val podcastUuid: String?,
        val artworkUrl: String? = null,
        val fallbackUrls: List<String> = emptyList(),
    ) : RequestType

    data class PodcastEpisode(val episode: PodcastEpisodeEntity, val useEpisodeArtwork: Boolean) : RequestType
    data class UserEpisode(val episode: UserEpisodeEntity, val useEpisodeArtwork: Boolean) : RequestType
    data class FileOrUrl(val filePathOrUrl: String) : RequestType
}

/**
 * Tries each URL in order. The caller's error callback is invoked only after every candidate has
 * failed, so callers can still show their own placeholder without breaking the retry chain.
 */
private class RetryWithUrlsListener(
    private val urls: List<String>,
    private val onSuccess: () -> Unit,
    private val onError: (Throwable) -> Unit,
) : ImageRequest.Listener {
    override fun onSuccess(request: ImageRequest, result: SuccessResult) = onSuccess()

    override fun onError(request: ImageRequest, result: ErrorResult) {
        val nextUrl = urls.firstOrNull()
        if (nextUrl == null) {
            onError(result.throwable)
            return
        }
        val newRequest = request.newBuilder()
            .data(nextUrl)
            .listener(RetryWithUrlsListener(urls.drop(1), onSuccess, onError))
            .build()
        request.context.imageLoader.enqueue(newRequest)
    }
}
