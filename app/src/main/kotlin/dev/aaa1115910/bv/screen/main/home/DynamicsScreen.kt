package dev.aaa1115910.bv.screen.main.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.tv.material3.OutlinedButton
import dev.aaa1115910.biliapi.entity.PlaybackAccess
import dev.aaa1115910.biliapi.entity.user.isChargingBadge
import dev.aaa1115910.bv.tv.component.TvAlertDialog
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.delay
import androidx.tv.material3.Text
import dev.aaa1115910.biliapi.entity.user.DynamicVideo
import dev.aaa1115910.bv.activities.video.UpInfoActivity
import dev.aaa1115910.bv.activities.video.VideoInfoActivity
import dev.aaa1115910.bv.component.LoadingTip
import dev.aaa1115910.bv.component.TvLazyVerticalGrid
import dev.aaa1115910.bv.component.videocard.SmallVideoCard
import dev.aaa1115910.bv.entity.carddata.VideoCardData
import dev.aaa1115910.bv.entity.proxy.ProxyArea
import dev.aaa1115910.bv.ui.effect.UiEffect
import dev.aaa1115910.bv.util.formatHourMinSec
import dev.aaa1115910.bv.util.toWanString
import dev.aaa1115910.bv.util.toast
import dev.aaa1115910.bv.viewmodel.home.DynamicViewModel
import dev.aaa1115910.bv.viewmodel.user.ToViewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

private data class ChargingVideoConfirmation(
    val video: DynamicVideo,
    val detailOnly: Boolean,
    val access: PlaybackAccess
)

@Composable
fun DynamicsScreen(
    modifier: Modifier = Modifier,
    dynamicViewModel: DynamicViewModel = koinViewModel(),
    toViewViewModel: ToViewViewModel = koinViewModel()
) {
    val gridState = rememberLazyGridState()   // 直接用 LazyVerticalGrid
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focusRequesterMap = remember { mutableMapOf<Long, FocusRequester>() }

    var checkingAccess by remember { mutableStateOf(false) }
    var pendingConfirmation by remember { mutableStateOf<ChargingVideoConfirmation?>(null) }
    val navigate: (DynamicVideo, Boolean) -> Unit = { dynamic, detailOnly ->
        val time = dynamic.pubTime.orEmpty()
        val isToday = time.contains("刚刚") || time.contains("分钟前") || time.contains("小时前") || time.contains("今天")
        if (isToday && !detailOnly) dynamicViewModel.playTodayVideos(dynamic)
        VideoInfoActivity.actionStart(
            context = context,
            fromController = detailOnly,
            aid = dynamic.aid,
            epid = dynamic.epid,
            proxyArea = ProxyArea.checkProxyArea(dynamic.title)
        )
    }
    val onClickVideo: (DynamicVideo, Boolean) -> Unit = { dynamic, detailOnly ->
        // 避免遥控器连击启动多个请求或多个页面；仅点击收费候选才查询。
        if (!checkingAccess && pendingConfirmation == null) {
            checkingAccess = true
            scope.launch {
                try {
                    if (dynamic.isChargingExclusive || isChargingBadge(dynamic.badge)) {
                        "正在确认播放权限…".toast(context)
                    }
                    when (val access = dynamicViewModel.checkPlaybackAccess(dynamic)) {
                        null, PlaybackAccess.Full -> navigate(dynamic, detailOnly)
                        else -> pendingConfirmation = ChargingVideoConfirmation(dynamic, detailOnly, access)
                    }
                } finally {
                    checkingAccess = false
                }
            }
        }
    }

    pendingConfirmation?.let { pending ->
        val cancelFocus = remember { FocusRequester() }
        TvAlertDialog(
            onDismissRequest = { pendingConfirmation = null },
            title = { Text("播放权限提示") },
            text = {
                Text(if (pending.access == PlaybackAccess.Unknown)
                    "无法确认播放权限，可能是网络异常或接口未提供权限信息。是否继续？"
                else "需充电，当前仅可试看。是否继续？")
            },
            confirmButton = {
                OutlinedButton(onClick = {
                    pendingConfirmation = null
                    navigate(pending.video, pending.detailOnly)
                }) { Text("继续") }
            },
            dismissButton = {
                OutlinedButton(
                    modifier = Modifier.focusRequester(cancelFocus),
                    onClick = { pendingConfirmation = null }
                ) { Text("取消") }
                LaunchedEffect(Unit) { cancelFocus.requestFocus() }
            }
        )
    }

    LaunchedEffect(dynamicViewModel.lastPlayedAid) {
        val lastPlayedAid = dynamicViewModel.lastPlayedAid
        if (lastPlayedAid != null) {
            val index = dynamicViewModel.dynamicList.indexOfFirst { it.aid == lastPlayedAid }
            if (index != -1) {
                gridState.scrollToItem(index)
                delay(150)
                focusRequesterMap[lastPlayedAid]?.requestFocus()
            }
            dynamicViewModel.clearLastPlayedAid()
        }
    }

    LaunchedEffect(Unit) {
        toViewViewModel.uiEvent.collect { event ->
            when (event) {
                is UiEffect.ShowToast -> {
                    event.message.toast(context)
                }
            }
        }
    }

    // 监听可见区最后一个 item 的 index，距离尾部 20 个就翻页
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .filter { index ->
                index != null && index >= dynamicViewModel.dynamicList.size - 20
            }
            .collect {
                scope.launch(Dispatchers.IO) {
                    dynamicViewModel.loadMore()
                }
            }
    }

    if (dynamicViewModel.isLogin) {
        TvLazyVerticalGrid(
            modifier = modifier,
            state = gridState,
            columns = GridCells.Fixed(4),
            contentPadding = PaddingValues(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(
                items = dynamicViewModel.dynamicList,
                key = { index, _ -> index }
            ) { _, item ->
                val itemRequester = remember(item.aid) { focusRequesterMap.getOrPut(item.aid) { FocusRequester() } }
                SmallVideoCard(
                    modifier = Modifier.focusRequester(itemRequester),
                    data = remember(item) {         // `VideoCardData` 只在 item 变动时重建
                        VideoCardData(
                            avid = item.aid,
                            title = item.title,
                            cover = item.cover,
                            playString = item.play.takeIf { it != -1 }.toWanString(),
                            danmakuString = item.danmaku.takeIf { it != -1 }.toWanString(),
                            upName = item.author,
                            timeString = (item.duration * 1000L).formatHourMinSec(),
                            pubTime = item.pubTime,
                            badge = item.badge,
                            isChargingExclusive = item.isChargingExclusive || isChargingBadge(item.badge)
                        )
                    },
                    onClick = { onClickVideo(item, false) },
                    onAddWatchLater = {
                        toViewViewModel.addToView(item.aid)
                    },
                    onGoToDetailPage = { onClickVideo(item, true) },
                    onGoToUpPage = {
                        UpInfoActivity.actionStart(context, item.authorMid, item.author)
                    }
                )
            }

            if (dynamicViewModel.loading)
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        LoadingTip()
                    }
                }

            if (!dynamicViewModel.hasMore)
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        modifier = Modifier
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        text = "没有更多了捏",
                        color = Color.White
                    )
                }
        }
    } else {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "请先登录")
        }
    }
}
