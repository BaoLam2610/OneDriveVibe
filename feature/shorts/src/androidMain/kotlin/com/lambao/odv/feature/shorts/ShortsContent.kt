@file:androidx.annotation.OptIn(UnstableApi::class)

package com.lambao.odv.feature.shorts

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.pager.PagerState
import com.lambao.odv.core.designsystem.component.ODVReselectEffect
import kotlin.math.ln
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.lambao.odv.core.designsystem.format.odvFormatDuration
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.lambao.odv.core.designsystem.component.ODVSpinner
import com.lambao.odv.core.designsystem.component.ODVViewerBufferSpinner
import com.lambao.odv.core.designsystem.component.ODVViewerButton
import com.lambao.odv.core.designsystem.component.ODVViewerError
import com.lambao.odv.core.designsystem.component.ODVViewerNetworkNotice
import com.lambao.odv.core.designsystem.component.ODVScrubState
import com.lambao.odv.core.designsystem.component.ODVViewerPill
import com.lambao.odv.core.designsystem.component.ODVViewerSeekPreview
import com.lambao.odv.core.designsystem.component.rememberODVScrubState
import com.lambao.odv.core.designsystem.icon.ODVIcon
import com.lambao.odv.core.designsystem.theme.ODVMediaColors
import com.lambao.odv.core.designsystem.theme.ODVSize
import com.lambao.odv.core.designsystem.theme.ODVTheme
import com.lambao.odv.core.domain.model.ItemKey
import com.lambao.odv.core.domain.model.ShortVideo
import com.lambao.odv.core.media.PlayerFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Giao diện tab Short (thiet-ke-ui.md mục 4.8, 5.5; SH1 → SH9): nền đen, vuốt dọc qua các video, không AppBar và không nút tương tác
 * (SV-06). Chỉ **một** bề mặt phát, gắn vào trang đang hiện (ADR-0024); trang khác chỉ vẽ thumbnail. [controller] null cho tới khi
 * player dựng xong.
 */
@Composable
internal fun ShortsContent(
    state: ShortsState,
    controller: ShortPlayerController?,
    reshuffledShown: Boolean,
    onIntent: (ShortsIntent) -> Unit,
    onPositionChanged: (Long) -> Unit,
    onPreload: (PreloadWindow) -> Unit,
    posterOf: (String) -> ImageBitmap?,
    reselectSignal: Int,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().background(ODVMediaColors.background)) {
        when (state.phase) {
            ShortsPhase.Loading -> ODVViewerBufferSpinner(
                label = stringResource(R.string.shorts_loading),
                modifier = Modifier.align(Alignment.Center),
            )
            // SH9 (SV-15): trạng thái trống trên nền đen, nút chuyển sang Cài đặt để tăng thời lượng tối đa.
            ShortsPhase.Empty -> ODVViewerError(
                title = stringResource(R.string.shorts_empty_title),
                modifier = Modifier.align(Alignment.Center),
                body = stringResource(R.string.shorts_empty_body, state.maxMinutes),
                icon = ODVIcon.Video,
                action = { ODVViewerButton(stringResource(R.string.shorts_open_settings), onOpenSettings) },
            )
            // Dựng lại Pager từ đầu mỗi lần danh sách được xây hoặc xáo lại (generation đổi).
            ShortsPhase.Ready -> key(state.generation) {
                ShortsPager(state, controller, reshuffledShown, onIntent, onPositionChanged, onPreload, posterOf, reselectSignal)
            }
        }
    }
}

@Composable
private fun BoxScope.ShortsPager(
    state: ShortsState,
    controller: ShortPlayerController?,
    reshuffledShown: Boolean,
    onIntent: (ShortsIntent) -> Unit,
    onPositionChanged: (Long) -> Unit,
    onPreload: (PreloadWindow) -> Unit,
    posterOf: (String) -> ImageBitmap?,
    reselectSignal: Int,
) {
    val ids = state.ids
    val currentOnIntent by rememberUpdatedState(onIntent)
    val currentOnPosition by rememberUpdatedState(onPositionChanged)
    val currentOnPreload by rememberUpdatedState(onPreload)
    val pagerState = rememberPagerState(initialPage = state.index.coerceIn(0, (ids.size - 1).coerceAtLeast(0))) { ids.size }
    val settled = pagerState.settledPage

    // Đang tự cuộn về đầu rồi xáo lại (chạm lại tab Short): không nạp video, không gắn bề mặt phát vào trang nào đi qua. Cờ này sống tới khi xáo lại
    // dựng Pager mới (key theo generation) nên không cần đặt lại.
    var autoScrolling by remember { mutableStateOf(false) }
    // DH-04 (2026-10-11): chạm lại tab Short khi đang ở video không phải đầu thì cuộn mượt về đầu rồi xáo lại; đang ở video đầu thì không làm gì
    // (xáo lại bằng kéo xuống, SV-03).
    ODVReselectEffect(reselectSignal) {
        if (pagerState.currentPage <= 0 && pagerState.currentPageOffsetFraction == 0f) {
            shortsLog.d { "[Short][UI] chạm lại tab Short: đang ở video đầu, bỏ qua" }
            return@ODVReselectEffect
        }
        shortsLog.i { "[Short][UI] chạm lại tab Short: cuộn về đầu từ trang ${pagerState.currentPage} rồi xáo lại" }
        autoScrolling = true
        controller?.pause()
        try {
            pagerState.scrollToFirstSmoothly()
        } catch (e: CancellationException) {
            // Người dùng chạm vào màn giữa lúc đang cuộn (Pager hủy hoạt ảnh) hoặc màn bị bỏ: trả quyền cho lần vuốt của họ, đừng để cờ kẹt làm
            // video không được nạp. Không xáo lại.
            autoScrolling = false
            shortsLog.i { "[Short][UI] cuộn về đầu bị ngắt giữa chừng, hủy việc xáo lại" }
            throw e
        }
        currentOnIntent(ShortsIntent.ReshuffleFromTab)
    }

    LaunchedEffect(Unit) {
        shortsLog.i { "[Short][UI] dựng Pager gen=${state.generation} index=${state.index} ${ids.size} video, player=${if (controller != null) "sẵn sàng" else "chưa có"}" }
    }

    // SV-04: báo ViewModel khi người dùng vuốt sang video khác (không báo trang mở đầu).
    LaunchedEffect(settled) {
        if (settled != state.index) currentOnIntent(ShortsIntent.PageSettled(settled))
    }

    // CD-14: phát đủ số lần thì dừng ở cuối để chuyển video. Video cuối danh sách không có gì để chuyển sang (SV-04) nên lặp mãi.
    // Đặt trước effect nạp video để lượt nạp kế tiếp đã có đúng chế độ lặp.
    val playLimit = if (settled < ids.lastIndex) state.shortRepeat.playLimit else null
    LaunchedEffect(controller, playLimit) { controller?.applyPlayLimit(playLimit) }

    // Nạp video của trang đang hiện. Cùng video và cùng đợt danh sách thì là quay lại tab: chỉ phát tiếp đúng vị trí (SV-11).
    val currentId = ids.getOrNull(settled)
    val currentVideo = currentId?.let { state.videos[it] }
    // Lưu ý: sau khi app bị khóa, controller.loadedId về null nhưng không phải key của effect này; nạp lại chạy được vì màn Khóa đẩy Màn chính ra
    // khỏi composition nên effect khởi động lại khi mở khóa. Nếu sau này Màn chính được giữ dưới màn Khóa thì phải thêm loadedId vào key.
    LaunchedEffect(controller, currentVideo?.item?.id, state.generation, autoScrolling) {
        val player = controller ?: return@LaunchedEffect
        if (autoScrolling) return@LaunchedEffect
        val video = currentVideo
        if (video == null) {
            // Chi tiết trang mới chưa có (hoặc bản ghi vừa bị xóa): trang vẽ đen, nên đừng để video trước còn phát tiếng ở phía sau.
            shortsLog.d { "[Short][UI] trang $settled chưa có chi tiết, tạm dừng video đang nạp" }
            player.pause()
            return@LaunchedEffect
        }
        val firstOfGeneration = player.loadedGeneration != state.generation
        shortsLog.d {
            "[Short][UI] quyết định nạp: trang=$settled id=${video.item.id.takeLast(ID_LOG_LENGTH)} đang nạp=${player.loadedId?.takeLast(ID_LOG_LENGTH)} " +
                "gen=${state.generation}/${player.loadedGeneration} → ${if (player.loadedId != video.item.id || firstOfGeneration) "nạp mới" else "phát tiếp"}"
        }
        if (player.loadedId != video.item.id || firstOfGeneration) {
            // Chỉ lần nạp đầu của một đợt danh sách mới dùng vị trí và trạng thái khôi phục (DH-06, SV-11).
            val restoring = firstOfGeneration && state.startPaused
            // Sau khi app bị khóa (CH-03) player đã bị dừng và bỏ nguồn: nạp lại đúng vị trí, giữ nguyên ý định dừng/phát của người dùng.
            val afterLock = if (firstOfGeneration) null else player.takeLockedResume(video.item.id)
            player.load(
                item = video.item,
                generation = state.generation,
                startPositionMs = if (firstOfGeneration) state.resumePositionMs else afterLock ?: 0L,
                autoPlay = if (afterLock != null) !player.userPaused else !restoring,
            )
            if (firstOfGeneration) currentOnIntent(ShortsIntent.RestoreConsumed)
        } else {
            player.resume()
        }
    }

    // CD-14: video đã phát đủ số lần thì cuộn mượt sang video kế tiếp. Chờ khi ngón tay còn trên thanh tua hoặc Pager còn đang cuộn: tua lại hay vuốt
    // đi thì `endedHere`/`settled` đổi và effect này bị hủy. Người dùng đang tạm dừng hoặc video lỗi (SV-14) thì không tự chuyển.
    var seekTouching by remember { mutableStateOf(false) }
    val endedHere = controller != null && currentId != null &&
        controller.endedItemId == currentId && controller.loadedGeneration == state.generation
    LaunchedEffect(controller, endedHere, settled, playLimit) {
        val player = controller ?: return@LaunchedEffect
        if (!endedHere) return@LaunchedEffect
        if (playLimit == null) {
            player.replayFromStart()
            return@LaunchedEffect
        }
        while (true) {
            snapshotFlow {
                // Kiểm lại endedItemId: chạm phát hoặc tua lại vừa đưa video ra khỏi điểm cuối, trước khi effect này kịp bị hủy.
                player.endedItemId == currentId && !seekTouching && !autoScrolling && !pagerState.isScrollInProgress && !player.userPaused && player.failure == null
            }.first { it }
            shortsLog.i { "[Short][Repeat] đã phát đủ $playLimit lần, sang trang ${settled + 1}" }
            try {
                pagerState.animateScrollToPage(settled + 1)
                return@LaunchedEffect
            } catch (e: CancellationException) {
                // Effect bị hủy thì thoát; còn lại là ngón tay chạm vào giữa lúc cuộn: chờ thả tay, vẫn ở video này thì chuyển lại.
                ensureActive()
                shortsLog.d { "[Short][Repeat] cuộn sang video kế tiếp bị ngắt, chờ thả tay" }
                withFrameNanos { }
            }
        }
    }

    // SV-13: tải trước đầu các video kế cận (kế tiếp trước, rồi video trước), chỉ sau khi video đang xem đã lên hình để không giành băng thông
    // với nó. Mất mạng thì holder tự bỏ qua. Video kế tiếp còn được chuẩn bị sẵn trong RAM (ADR-0028) nên holder cần cả chỉ số trang.
    val currentRendered = controller != null && currentId != null && controller.renderedItemId == currentId
    // Video đang xem lỗi (không giải mã được, link hỏng...) thì không bao giờ vẽ khung hình đầu và cũng không còn gì để tranh băng thông: vẫn phải
    // tải trước, nếu không video kế tiếp phải mở bằng nguồn thường (log 2026-10-12: 2114ms thay vì ~300ms sau một video lỗi).
    val currentFailed = controller != null && currentId != null && controller.failedItemId == currentId
    val currentSettled = currentRendered || currentFailed
    val nextVideo = ids.getOrNull(settled + 1)?.let { state.videos[it] }
    val previousVideo = ids.getOrNull(settled - 1)?.let { state.videos[it] }
    LaunchedEffect(currentSettled, settled, state.generation, nextVideo?.item?.id, previousVideo?.item?.id) {
        if (currentSettled && currentId != null && (nextVideo != null || previousVideo != null)) {
            currentOnPreload(PreloadWindow(settled, currentId, nextVideo, previousVideo))
        }
    }

    // SV-07: đọc vị trí theo nhịp ngắn cho thanh tiến độ, đồng thời để màn lưu lại cho lần khôi phục.
    LaunchedEffect(controller) {
        val player = controller ?: return@LaunchedEffect
        while (isActive) {
            player.refreshProgress()
            currentOnPosition(player.positionMs)
            delay(ShortsConstants.PROGRESS_TICK_MS)
        }
    }

    // SV-11: tạm dừng khi rời tab, xuống nền hoặc bị khóa; quay lại thì phát tiếp (trừ khi người dùng đã tạm dừng).
    if (controller != null) {
        LifecycleResumeEffect(controller) {
            shortsLog.d { "[Short][UI] vào/tiếp tục màn hình" }
            // Chỉ phát tiếp video của đúng đợt danh sách này: sau khi xáo lại, player còn video đợt cũ cho tới khi load chạy xong.
            if (controller.loadedGeneration == state.generation) controller.resume()
            onPauseOrDispose {
                shortsLog.d { "[Short][UI] rời/tạm dừng màn hình (đổi tab, xuống nền hoặc bị khóa)" }
                controller.pause()
            }
        }
    }

    // SV-05: giữ màn hình sáng khi đang phát.
    val view = LocalView.current
    val playing = controller?.isPlaying == true
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    val thresholdPx = with(LocalDensity.current) { ShortsConstants.RESHUFFLE_PULL_DP.dp.toPx() }
    val reshuffle = remember(pagerState, thresholdPx) {
        ReshuffleConnection(
            thresholdPx = thresholdPx,
            // Dùng chỉ số trang chứ không dùng canScrollBackward: thuộc tính đó cập nhật chậm một khung nên có lúc còn `true` dù Pager đã về 0.
            canPull = { pagerState.currentPage == 0 },
            onTrigger = { currentOnIntent(ShortsIntent.Reshuffle) },
        )
    }
    val scope = rememberCoroutineScope()
    val nextLabel = stringResource(R.string.shorts_action_next)
    val previousLabel = stringResource(R.string.shorts_action_previous)
    val reshuffleLabel = stringResource(R.string.shorts_action_reshuffle)

    Box(
        Modifier
            .fillMaxSize()
            .nestedScroll(reshuffle)
            // TalkBack: thay thao tác vuốt bằng hành động tùy chỉnh (thiet-ke-ui.md mục 4.8).
            .semantics {
                customActions = buildList {
                    if (settled < ids.lastIndex) {
                        add(CustomAccessibilityAction(nextLabel) { scope.launch { pagerState.animateScrollToPage(settled + 1) }; true })
                    }
                    if (settled > 0) {
                        add(CustomAccessibilityAction(previousLabel) { scope.launch { pagerState.animateScrollToPage(settled - 1) }; true })
                    } else {
                        add(CustomAccessibilityAction(reshuffleLabel) { currentOnIntent(ShortsIntent.Reshuffle); true })
                    }
                }
            },
    ) {
        VerticalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 0,
            key = { ids[it] },
        ) { page ->
            ShortPage(
                video = state.videos[ids[page]],
                controller = controller,
                poster = posterOf(ids[page]),
                isCurrent = page == settled && !autoScrolling,
                // SV-09, TA-05: tên tài khoản chỉ có ở phạm vi Tất cả (accountNames rỗng ở phạm vi khác).
                accountName = ItemKey.accountIdOf(ids[page])?.let { state.accountNames[it] },
            )
        }

        // SV-07: thanh tiến độ mỏng sát mép trên thanh đáy; chạm vào thì hiện thanh tua, đang tạm dừng cũng hiện.
        val loaded = controller?.takeIf { it.loadedId == currentId }
        if (loaded != null) {
            ShortSeek(loaded, seekTouching, { seekTouching = it }, Modifier.align(Alignment.BottomCenter))
        }

        // SH6: vòng xáo lại trượt xuống theo ngón tay khi kéo ở video đầu (SV-03).
        // Đọc `pull` trong composable con để chỉ vòng này dựng lại theo từng px kéo, không kéo theo cả Pager.
        ReshuffleIndicator(reshuffle, Modifier.align(Alignment.TopCenter))
        AnimatedVisibility(
            visible = reshuffledShown,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 16.dp),
            enter = fadeIn(tween(ShortsConstants.PAUSE_FADE_MS)),
            exit = fadeOut(tween(ShortsConstants.PAUSE_FADE_MS)),
        ) {
            ODVViewerPill(text = stringResource(R.string.shorts_reshuffled), live = true)
        }
    }
}

/** SH6: vòng xáo lại trượt xuống theo ngón tay khi kéo ở video đầu (SV-03); không vẽ gì khi chưa kéo. */
@Composable
private fun ReshuffleIndicator(reshuffle: ReshuffleConnection, modifier: Modifier = Modifier) {
    if (reshuffle.pull <= 0f) return
    Box(
        modifier
            .statusBarsPadding()
            .padding(top = 12.dp)
            .offset { IntOffset(0, (reshuffle.pull * 0.5f).roundToInt()) }
            .graphicsLayer { alpha = reshuffle.progress }
            .size(40.dp)
            .background(ODVMediaColors.pill, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        ODVIcon(ODVIcon.Sync, contentDescription = null, tint = ODVMediaColors.onMedia, size = 24.dp)
    }
}

/**
 * Một trang video. Bề mặt phát chỉ dựng ở trang đang hiện và đúng video player đang nạp; trước khung hình đầu là nền đen kèm spinner (SH5,
 * không dùng thumbnail của OneDrive vì nó không phải khung hình đầu và gây nháy). Khung hình theo [decideFit] (SV-08), tên tệp và thư mục
 * chứa nó luôn hiện ở góc dưới trái (SV-09).
 */
@Composable
private fun ShortPage(
    video: ShortVideo?,
    controller: ShortPlayerController?,
    poster: ImageBitmap?,
    isCurrent: Boolean,
    accountName: String? = null,
) {
    val item = video?.item
    val playingLabel = stringResource(R.string.shorts_state_playing)
    val pausedLabel = stringResource(R.string.shorts_state_paused)
    val tapPauseLabel = stringResource(R.string.shorts_action_pause)
    val tapPlayLabel = stringResource(R.string.shorts_action_play)
    val loadingLabel = stringResource(R.string.shorts_loading)
    val rootLabel = stringResource(R.string.shorts_root)

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(ODVMediaColors.background).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        // Chưa có thông tin video này (đang nạp từ Room): để trang đen.
        if (item == null || video == null) return@BoxWithConstraints

        val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 0f
        val active = if (isCurrent && controller != null && controller.loadedId == item.id) controller else null
        val rendered = active != null && active.renderedItemId == item.id
        val failure = active?.takeIf { it.failedItemId == item.id }?.failure
        // Poster là khung hình đầu thật nên tỉ lệ của nó chính xác hơn đoán từ metadata (khi player chưa báo tỉ lệ).
        val posterAspect = poster?.let { it.width.toFloat() / it.height } ?: 0f
        val aspect = active?.videoAspect?.takeIf { it > 0f } ?: posterAspect.takeIf { it > 0f } ?: item.video.guessAspect()
        val fit = decideFit(aspect, containerAspect)
        val paused = active?.userPaused == true

        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = item.name + ", " + if (paused) pausedLabel else playingLabel
                },
            contentAlignment = Alignment.Center,
        ) {
            if (active != null) {
                PlayerSurface(
                    player = active.player,
                    modifier = when {
                        aspect <= 0f -> Modifier.fillMaxSize()
                        fit == ShortFit.Cover -> Modifier.coverAspect(aspect)
                        else -> Modifier.aspectRatio(aspect)
                    }
                        // TextureView giữ lại khung hình cuối của video trước: ẩn tới khi video này vẽ khung đầu.
                        .graphicsLayer { alpha = if (rendered) 1f else 0f },
                    surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                )
            }
            // Cố ý KHÔNG dùng thumbnail của OneDrive làm poster (kiểm tay 2026-10-11): nó không phải khung hình đầu nên hình bị nháy khi khung thật
            // hiện ra. Poster ở đây là chính khung hình đầu (FirstFrameProvider, lấy sẵn cho video kế cận), vẽ cùng khung với bề mặt phát nên lúc
            // bề mặt vẽ khung đầu thì hai ảnh trùng nhau, không nháy. Chưa có poster (chưa lấy kịp hoặc máy không giải mã được) thì giữ nền đen.
            if (poster != null && !rendered) {
                Image(
                    bitmap = poster,
                    contentDescription = null,
                    modifier = when {
                        aspect <= 0f -> Modifier.fillMaxSize()
                        fit == ShortFit.Cover -> Modifier.coverAspect(aspect)
                        else -> Modifier.aspectRatio(aspect)
                    },
                )
            }
            // Spinner chỉ hiện khi phải chờ quá SPINNER_DELAY_MS (video đã tải trước thường lên hình sau vài trăm ms, hiện ngay chỉ gây nháy).
            // Có poster cũng vậy: lên hình nhanh thì người xem không thấy spinner, còn kẹt lâu (mạng chậm, đệm) thì vẫn có dấu hiệu đang tải
            // thay vì một ảnh tĩnh trông như treo.
            val waiting = isCurrent && !rendered && failure == null
            var spinnerVisible by remember(item.id) { mutableStateOf(false) }
            LaunchedEffect(waiting, item.id) {
                spinnerVisible = false
                if (waiting) {
                    delay(ShortsConstants.SPINNER_DELAY_MS)
                    spinnerVisible = true
                }
            }
            if (waiting && spinnerVisible) {
                ODVSpinner(
                    size = 36.dp,
                    color = ODVMediaColors.onMedia,
                    trackColor = ODVMediaColors.track,
                    modifier = Modifier.semantics { contentDescription = loadingLabel },
                )
            }
            // SV-06: chạm một lần để tạm dừng/phát tiếp. Không có tua, chạm đúp, zoom hay khóa thao tác.
            if (active != null && failure == null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = if (paused) tapPlayLabel else tapPauseLabel,
                            onClick = active::togglePlay,
                        ),
                )
            }
            AnimatedVisibility(
                visible = active != null && paused && failure == null,
                enter = fadeIn(tween(ShortsConstants.PAUSE_FADE_MS)),
                exit = fadeOut(tween(ShortsConstants.PAUSE_FADE_MS)),
            ) {
                Box(Modifier.size(ODVSize.playButton).background(ODVMediaColors.pill, CircleShape), contentAlignment = Alignment.Center) {
                    ODVIcon(ODVIcon.Play, contentDescription = null, tint = ODVMediaColors.onMedia, size = 36.dp)
                }
            }
            if (failure != null && active != null) ShortFailure(failure, item.name, active)
            ShortInfo(
                name = item.name,
                // "Bao Lam · Ảnh du lịch" ở phạm vi Tất cả tài khoản (SV-09); một tài khoản thì chỉ có thư mục.
                folder = listOfNotNull(accountName, video.folderName ?: rootLabel).joinToString(" · "),
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

/**
 * Thẻ lỗi (SH7, SH8; SV-14): mất mạng có nút Tiếp tục; các lỗi khác báo rõ nguyên nhân, **không** đếm ngược và **không** tự chuyển, người
 * dùng tự vuốt sang video khác. Chỉ lỗi chung mới có nút Thử lại.
 */
@Composable
private fun BoxScope.ShortFailure(failure: PlayerFailure, fileName: String, controller: ShortPlayerController) {
    if (failure == PlayerFailure.Network) {
        ODVViewerNetworkNotice(
            title = stringResource(R.string.shorts_error_network_title),
            body = stringResource(R.string.shorts_error_network_body),
            actionLabel = stringResource(R.string.shorts_resume),
            onAction = controller::retry,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp),
            // VD-16: nút chỉ bật khi có mạng lại (NetworkMonitor); lúc tắt có dòng nhắc.
            actionEnabled = controller.isOnline,
            hint = stringResource(R.string.shorts_error_network_hint),
        )
        return
    }
    val (title, body) = when (failure) {
        PlayerFailure.Unsupported -> R.string.shorts_error_unsupported_title to R.string.shorts_error_unsupported_body
        PlayerFailure.Removed -> R.string.shorts_error_removed_title to R.string.shorts_error_removed_body
        else -> R.string.shorts_error_other_title to R.string.shorts_error_other_body
    }
    ODVViewerError(
        title = stringResource(title),
        body = stringResource(body),
        fileLine = fileName,
        modifier = Modifier.align(Alignment.Center),
        action = if (failure == PlayerFailure.Other) {
            { ODVViewerButton(stringResource(R.string.shorts_retry), controller::retry, filled = true) }
        } else {
            null
        },
    )
}

/** Tên tệp và thư mục chứa nó (SV-09): chữ mờ, một dòng mỗi thứ, cắt "…" khi dài; dải gradient `media.scrim` phía sau cho dễ đọc, không bấm được. */
@Composable
private fun ShortInfo(name: String, folder: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(INFO_HEIGHT)
            .background(Brush.verticalGradient(listOf(Color.Transparent, ODVMediaColors.scrim)))
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Column {
            Text(
                name,
                style = ODVTheme.typography.bodyStrong,
                color = ODVMediaColors.onMediaMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                folder,
                style = ODVTheme.typography.caption,
                color = ODVMediaColors.onMediaFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Thanh tiến độ kiêm thanh tua của Short (SV-07): một [ShortSeekBar] duy nhất, dạng thanh mảnh khi đang phát; **chạm vào vùng thanh** hoặc **khi
 * người dùng đang tạm dừng** thì nở ra thành thanh tua (rãnh 4, núm 16, vùng chạm 48, rãnh sát đường tiếp xúc với thanh đáy). Khi đang chạm còn hiện viên thời gian
 * "đang kéo / tổng" và khung xem trước bám theo con trỏ (ADR-0032). Video vẫn phát trong lúc kéo; tua thật khi **nhả tay**
 * ([ShortPlayerController.seekTo]), không đổi trạng thái phát/dừng. Giữ yên quá 5 giây thì hủy lần tua ([ODVScrubState]). Thanh nằm trên Pager nên cú vuốt bắt đầu ở đây không làm đổi video.
 */
@Composable
private fun ShortSeek(
    controller: ShortPlayerController,
    touching: Boolean,
    onTouchingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnTouching by rememberUpdatedState(onTouchingChange)
    val scrub = rememberODVScrubState {
        shortsLog.i { "[Short][Seek] giữ yên thanh tua quá lâu, hủy lần tua" }
        controller.endPreview()
    }
    val duration = controller.durationMs
    // Không kéo thì thanh theo vị trí phát thật.
    val played = scrub.fraction ?: fraction(controller.positionMs, duration)
    val seekVisible = touching || controller.userPaused
    // 0 = thanh mảnh, 1 = thanh tua có núm; hoạt ảnh liên tục của cùng một thanh (xem ShortSeekBar), không còn hai thanh mờ dần chéo nhau.
    val expanded by animateFloatAsState(
        targetValue = if (seekVisible) 1f else 0f,
        animationSpec = tween(ShortsConstants.PAUSE_FADE_MS),
        label = "shortSeekExpanded",
    )
    // Kéo chỉ đổi khung xem trước, nhả tay mới tua (SV-07). Dùng chung cho vùng chạm của chính thanh và dải bảo vệ trên thanh đáy (ODVShortSeekGuard); cập nhật theo từng lần dựng lại để thấy thời lượng mới nhất.
    val seekHandler by rememberUpdatedState<(Float) -> Unit> { fraction ->
        if (duration > 0L && scrub.update(fraction)) controller.previewAt((fraction * duration).toLong())
    }
    val finishHandler by rememberUpdatedState {
        val target = scrub.finish()
        controller.endPreview()
        if (target != null) controller.seekTo((target * duration).toLong())
    }
    val cancelHandler by rememberUpdatedState {
        scrub.reset()
        controller.endPreview()
    }
    // Dải bảo vệ phủ lên đầu thanh đáy chuyển cử chỉ vào đây, để chạm hụt xuống dưới đường tiếp xúc vẫn là tua, không rơi vào tab.
    val guard = LocalODVShortSeekGuard.current
    DisposableEffect(guard, controller) {
        // Cử chỉ đang giữ ở dải có thể sống lâu hơn thanh tua (đổi video giữa lúc kéo): sau khi bị hủy, mọi lời gọi muộn đều bị bỏ qua để
        // không tua nhầm video mới.
        var disposed = false
        val target = object : ODVShortSeekGuard.Target {
            override fun onTouch(down: Boolean) {
                if (disposed) return
                shortsLog.d { "[Short][Seek] ${if (down) "chạm" else "nhả"} qua dải bảo vệ" }
                currentOnTouching(down)
            }

            override fun onSeek(fraction: Float) {
                if (!disposed) seekHandler(fraction)
            }

            override fun onFinish() {
                if (!disposed) finishHandler()
            }

            override fun onCancel() {
                if (!disposed) cancelHandler()
            }
        }
        guard?.target = target
        onDispose {
            disposed = true
            if (guard?.target === target) guard.target = null
            // Thanh rời màn giữa lúc kéo (đổi tab, xuống nền, video khác) thì onSeekFinished không bao giờ chạy: bỏ lần kéo, không tua.
            scrub.reset()
            // Sự kiện nhả tay cũng không tới nữa: đừng để cờ kẹt làm video không tự chuyển (CD-14).
            currentOnTouching(false)
            controller.clearPreview()
        }
    }
    val description = stringResource(R.string.shorts_seek_description)
    val valueDescription = stringResource(
        R.string.shorts_seek_value,
        odvFormatDuration((played * duration).toLong()),
        odvFormatDuration(duration),
    )
    Box(modifier.fillMaxWidth()) {
        // Khung xem trước và viên thời gian hiện/ẩn bằng fade thay vì bật tắt đột ngột (kiểm tay 2026-10-11: chạm vào thanh tua thấy nháy).
        AnimatedVisibility(
            visible = scrub.isActive && duration > 0L,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = ODVSize.seekTouch + 8.dp),
            enter = fadeIn(tween(ShortsConstants.PAUSE_FADE_MS)),
            exit = fadeOut(tween(ShortsConstants.PAUSE_FADE_MS)),
        ) {
            val frame by controller.previewFrame.collectAsState()
            // Lúc mờ đi vẫn giữ ảnh và chỗ vừa nhả (lastFraction), không biến mất trước viên thời gian hay nhảy về vị trí đang phát.
            val held = remember { arrayOfNulls<Bitmap>(1) }
            if (scrub.isActive) held[0] = frame
            val shown = held[0]
            ODVViewerSeekPreview(
                frame = remember(shown) { shown?.asImageBitmap() },
                timeText = "${odvFormatDuration((scrub.lastFraction * duration).toLong())} / ${odvFormatDuration(duration)}",
                position = scrub.lastFraction,
                edge = 8.dp,
            )
        }
        // Thanh luôn có mặt (dạng mảnh khi không chạm) nên vùng chạm 48 luôn nhận chạm và thanh tự nở ra. Không chừa lề trái phải: thanh phẳng,
        // liền hai mép màn (kiểm tay 2026-10-11).
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .observeTouch { isTouching ->
                    currentOnTouching(isTouching)
                    shortsLog.d { "[Short][Seek] ${if (isTouching) "chạm vào thanh tua" else "nhả tay khỏi thanh tua"}" }
                },
        ) {
            ShortSeekBar(
                position = played,
                buffered = fraction(controller.bufferedPositionMs, duration),
                onSeek = seekHandler,
                contentDescription = description,
                valueDescription = valueDescription,
                onSeekFinished = finishHandler,
                onSeekCancelled = cancelHandler,
                expanded = expanded,
            )
        }
    }
}

/**
 * Báo ngón tay đang chạm vùng này hay không, **không** chiếm cử chỉ: đọc sự kiện ở lượt Initial/Final nên thanh tua bên trong vẫn nhận chạm và
 * kéo bình thường.
 */
private fun Modifier.observeTouch(onTouching: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onTouching(true)
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
        } while (event.changes.any { it.pressed })
        onTouching(false)
    }
}

private fun fraction(valueMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else (valueMs.toFloat() / durationMs).coerceIn(0f, 1f)

/** Cao của dải gradient sau tên tệp (thiet-ke-ui.md mục 4.8). */
private val INFO_HEIGHT = 96.dp

/** Id Graph dài; log chỉ ghi chừng này ký tự cuối (cùng quy ước với `:core:media`, CH-06). */
private const val ID_LOG_LENGTH = 8

/**
 * Cuộn mượt về video đầu bằng **một** hoạt ảnh liên tục theo quãng đường thật (số trang × chiều cao trang), thay cho `animateScrollToPage`: hàm đó với
 * trang ở xa sẽ nhảy tức thì tới gần đích rồi mới trượt nên thấy giật. Thời gian tăng theo logarit của số trang (320ms + 90ms × ln(1 + số trang), tối đa
 * 900ms) và giảm tốc cuối (FastOutSlowIn), nên chỉ số rất cao vẫn nhanh mà không xô cứng. Pager chỉ dựng các trang đang hiện nên quãng dài không tốn kém.
 */
private suspend fun PagerState.scrollToFirstSmoothly() {
    val pageSize = layoutInfo.pageSize + layoutInfo.pageSpacing
    val pages = currentPage + currentPageOffsetFraction
    if (pageSize <= 0 || pages <= 0f) {
        scrollToPage(0)
        return
    }
    val duration = (ShortsConstants.SCROLL_TOP_BASE_MS + ShortsConstants.SCROLL_TOP_LOG_MS * ln(1f + pages))
        .toInt()
        .coerceAtMost(ShortsConstants.SCROLL_TOP_MAX_MS)
    animateScrollBy(value = -pages * pageSize, animationSpec = tween(durationMillis = duration, easing = FastOutSlowInEasing))
    // Phòng sai số số thực: bảo đảm dừng đúng đầu trang 0.
    if (currentPage != 0 || currentPageOffsetFraction != 0f) scrollToPage(0)
}
