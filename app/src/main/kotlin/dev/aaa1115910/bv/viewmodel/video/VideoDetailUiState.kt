package dev.aaa1115910.bv.viewmodel.video

import dev.aaa1115910.biliapi.entity.FavoriteFolderMetadata
import dev.aaa1115910.biliapi.entity.user.Author
import dev.aaa1115910.biliapi.entity.video.Tag
import dev.aaa1115910.biliapi.entity.video.VideoDetail.Stat
import dev.aaa1115910.biliapi.entity.video.VideoPage
import dev.aaa1115910.biliapi.entity.video.season.UgcSeason
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import java.util.Date

data class VideoDetailUiState(
    val videoDetailState: VideoDetailState? = null,
    val loadingState: VideoInfoState = VideoInfoState.Loading,
    val errorTip: String = "",
    val isFollowingUp: Boolean = false,
    val showVideoInfo: Boolean = true,
    val fromSeason: Boolean = false,
    val fromController: Boolean = false,
    val favoriteFolders: List<FavoriteFolderMetadata> = emptyList(),
    val videoFavoriteFolderIds: Set<Long> = emptySet()
) {
    val shouldDirectlyPlay: Boolean
        get() = !fromController && (fromSeason || !showVideoInfo)

    val shouldShowLoading: Boolean
        get() = loadingState == VideoInfoState.Loading ||
                videoDetailState?.redirectToEp == true ||
                (shouldDirectlyPlay && loadingState != VideoInfoState.Error)
}

internal fun VideoDetailState.withSectionOrder(reversedSections: Set<String>): VideoDetailState {
    val season = ugcSeason ?: return this
    if (reversedSections.isEmpty()) return this
    val sections = season.sections.map { section ->
        if ("${season.id}:${section.id}" in reversedSections) {
            section.copy(episodes = section.episodes.reversed())
        } else section
    }
    return copy(ugcSeason = season.copy(sections = sections))
}

data class VideoDetailState(
    val aid: Long = 0,
    val bvid: String? = null,
    val cid: Long,
    val epid: Int? = null,
    val cover: String,
    val title: String,
    val publishDate: Date,
    val stat: Stat,
    val author: Author,
    val tags: List<Tag>,
    val isUpowerExclusive: Boolean = false,
    val redirectToEp: Boolean,
    val argueTip: String?,
    val description: String,
    val pages: List<VideoPage>,
    val relatedVideos: List<VideoCardData>,
    val ugcSeason: UgcSeason?,
    val lastPlayedCid: Long,
    val lastPlayedTime: Int,
    val isLiked: Boolean,
    val isCoined: Boolean,
    val isFavorite: Boolean,
)
