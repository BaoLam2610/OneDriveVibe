@file:androidx.annotation.OptIn(UnstableApi::class)

package com.lambao.odv.feature.shorts

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.lambao.odv.core.domain.model.DriveItem
import com.lambao.odv.core.media.ExoPlayerHandle
import com.lambao.odv.core.media.NextVideoPreload
import com.lambao.odv.core.media.PlayerFailure
import com.lambao.odv.core.media.SeekPreviewTarget
import com.lambao.odv.core.media.VideoCache
import com.lambao.odv.core.media.VideoDecoders
import com.lambao.odv.core.media.codecExceptionDetail
import com.lambao.odv.core.media.describe
import com.lambao.odv.core.media.failedDecoderName
import com.lambao.odv.core.media.streamMediaItem
import com.lambao.odv.core.media.toFailure
import com.lambao.odv.core.media.videoCacheKey
import kotlinx.coroutines.flow.StateFlow

/**
 * Cầu nối giữa **một** ExoPlayer của tab Short và Compose (ADR-0024): giữ trạng thái phát dưới dạng state để giao diện đọc trực tiếp.
 * Chỉ khác [VideoPlayerController] của màn Xem video ở chỗ không có tua, tốc độ, khóa thao tác; video tự lặp lại theo [applyPlayLimit] (SV-05) và tốc độ luôn
 * 1x. Mọi hàm gọi trên luồng chính. Do [ShortPlayerHolder] sở hữu để đổi tab chỉ tạm dừng chứ không giải phóng (SV-11).
 */
@Stable
internal class ShortPlayerController(
    handle: ExoPlayerHandle,
    private val videoCache: VideoCache,
) : Player.Listener {

    val player: ExoPlayer = handle.player
    private val decoders: VideoDecoders = handle.decoders
    private val streamUrls = handle.streamUrls
    private val seekPreview = handle.seekPreview

    /** Tải trước video kế tiếp vào RAM (ADR-0028); null khi player không dựng kèm manager. Do [ShortPlayerHolder] điều khiển, đây chỉ để lấy nguồn ở [load]. */
    private val nextPreload = handle.nextPreload

    /** `MediaItem` thường của video đang nạp, để mở lại khi nguồn tải trước không dùng được nữa ([fallbackToPlainSource]). */
    private var plainItem: MediaItem? = null

    /** Video đang nạp bằng nguồn lấy từ [NextVideoPreload] (true) hay `setMediaItem` thường (false); chỉ để ghi log và quyết định đường lùi. */
    private var usingPreloaded = false

    /**
     * Có mạng hay không, do [ShortPlayerHolder] cập nhật từ `NetworkMonitor`. Nút "Tiếp tục" ở thẻ mất mạng chỉ bật khi `true` (VD-16, SV-14).
     * Là Compose state để thẻ đổi ngay khi mạng trở lại.
     */
    var isOnline by mutableStateOf(true)

    /** Video và vị trí đang phát lúc app bị khóa, để nạp lại đúng chỗ sau khi mở khóa ([onAppLocked], [takeLockedResume]). */
    private var lockedResume: Pair<String, Long>? = null

    /** Số lần đã chặn bộ giải mã chết và phát lại cho video đang nạp (giới hạn [ShortsConstants.MAX_DECODER_RETRIES]). */
    private var decoderRetries = 0

    /**
     * Video đang nạp và đợt danh sách ([ShortsState.generation]) của nó, để biết khi nào cần nạp lại và khi nào chỉ cần phát tiếp.
     * **Phải là Compose state**: giao diện quyết định dựng bề mặt phát theo [loadedId]; là biến thường thì trang không dựng lại sau khi
     * [load] đổi nó, bề mặt không được gắn và video đứng hình dù tiếng và thanh tiến độ vẫn chạy (lỗi 2026-10-11).
     */
    var loadedId by mutableStateOf<String?>(null)
        private set
    var loadedGeneration by mutableIntStateOf(-1)
        private set

    /** Mốc (elapsedRealtime) bắt đầu nạp video hiện tại, để log thời gian tới khung hình đầu. */
    private var loadStartedAt = 0L

    var isPlaying by mutableStateOf(false)
        private set
    var playbackState by mutableIntStateOf(Player.STATE_IDLE)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var bufferedPositionMs by mutableLongStateOf(0L)
        private set

    /** 0 khi chưa biết; trước khi player đọc được thì dùng thời lượng Room để thanh tiến độ có sẵn. */
    var durationMs by mutableLongStateOf(0L)
        private set

    /** Tỉ lệ khung hình thật sau khi giải mã (đã tính hướng xoay và pixel ratio, SV-08); 0 khi chưa biết. */
    var videoAspect by mutableFloatStateOf(0f)
        private set

    /** Id video đã vẽ khung hình đầu. So theo id: ngay sau khi chuyển video, khung hình cuối của video trước còn lưu trên TextureView. */
    var renderedItemId by mutableStateOf<String?>(null)
        private set

    var failure by mutableStateOf<PlayerFailure?>(null)
        private set
    var failedItemId by mutableStateOf<String?>(null)
        private set

    /** Người dùng chủ động tạm dừng (SV-06) hoặc video nằm chờ sau khi khôi phục (DH-06): không tự phát tiếp khi quay lại tab. */
    var userPaused by mutableStateOf(false)
        private set

    /** Tổng số lần phát trước khi dừng ở cuối để giao diện chuyển video (CD-14); null là lặp mãi. */
    private var playLimit: Int? = null

    /** Số lần video [loadedId] đã chạy hết và tự lặp lại. */
    private var completedPlays = 0

    /** Video mà [completedPlays] đang đếm; không bị xóa khi app khóa. */
    private var countedId: String? = null

    /** Video đã phát đủ số lần và đang dừng ở cuối (SV-05). Theo id chứ không chỉ theo trạng thái ENDED, để không chuyển nhầm video vừa nạp. */
    var endedItemId by mutableStateOf<String?>(null)
        private set

    init {
        player.addListener(this)
        // SV-05: mặc định chạy hết thì tự lặp lại từ đầu (xem updateRepeatMode), tốc độ luôn 1x, có tiếng (âm lượng chỉnh bằng phím của máy).
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.setPlaybackSpeed(1f)
        player.volume = 1f
        // Ghi bộ giải mã video thật sự được dùng và số khung rớt, để so phần cứng với FFmpeg dự phòng (ADR-0018) khi vuốt nhanh.
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                shortsLog.i { "[Short][Decoder] bộ giải mã $decoderName (khởi tạo ${initializationDurationMs}ms)" }
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                shortsLog.w { "[Short][Decoder] rớt $droppedFrames khung trong ${elapsedMs}ms vị trí=${player.currentPosition}ms" }
            }
        })
    }

    /**
     * Nạp [item] để phát từ [startPositionMs]. Địa chỉ ảo kèm khóa cache theo id và `cTag` (BN-02): link ký thật chỉ được lấy lúc mở
     * kết nối ở `StreamDataSource`. [autoPlay] false cho video khôi phục sau khi tiến trình bị thu hồi (nằm chờ ở trạng thái tạm dừng).
     */
    suspend fun load(item: DriveItem, generation: Int, startPositionMs: Long, autoPlay: Boolean) {
        failure = null
        failedItemId = null
        endedItemId = null
        // Nạp lại đúng video đang xem sau khi mở khóa thì giữ số lần đã phát; loadedId đã bị onAppLocked xóa nên so bằng countedId.
        if (item.id != countedId || generation != loadedGeneration) completedPlays = 0
        countedId = item.id
        updateRepeatMode()
        // Video mới: bộ giải mã bị chặn vì video trước không được áp sang video này.
        decoders.reset()
        decoderRetries = 0
        renderedItemId = null
        videoAspect = 0f
        positionMs = startPositionMs.coerceAtLeast(0L)
        bufferedPositionMs = positionMs
        durationMs = item.durationMs ?: 0L
        loadedId = item.id
        loadedGeneration = generation
        loadStartedAt = SystemClock.elapsedRealtime()
        userPaused = !autoPlay
        val key = videoCacheKey(item.id, item.cTag)
        seekPreview.clear()
        previewTarget = SeekPreviewTarget(item.id, key, item.sizeBytes)
        val mediaItem = streamMediaItem(item.id, item.cTag)
        // Nguồn tải trước (ADR-0028) chỉ chuẩn bị từ đầu video, nên bắt đầu giữa chừng (khôi phục, mở khóa) thì mở như thường.
        val preloaded = if (startPositionMs <= 0L) nextPreload?.takeSource(item.id) else null
        plainItem = mediaItem
        usingPreloaded = preloaded != null
        shortsLog.i {
            "[Short] nạp id=${item.id.takeLast(ID_LOG_LENGTH)} bắt đầu=${startPositionMs}ms tự phát=$autoPlay thời lượng(Room)=${item.durationMs}ms " +
                "nguồn=${if (usingPreloaded) "ram" else "thường"}"
        }
        if (preloaded != null) {
            player.setMediaSource(preloaded, 0L)
        } else {
            player.setMediaItem(mediaItem, startPositionMs.coerceAtLeast(0L))
        }
        player.playWhenReady = autoPlay
        player.prepare()
        shortsLog.d { "[Short] đã prepare id=${item.id.takeLast(ID_LOG_LENGTH)} gen=$generation" }
        videoCache.dropStaleVersions(item.id, key)
    }

    /**
     * App bị khóa PIN (CH-03): dừng hẳn player, bỏ nguồn đang nạp và xóa link ký đang giữ (link cho phép tải tệp không cần token), nhưng giữ
     * nguyên ExoPlayer và bộ giải mã (ADR-0024 mục 6). Nhớ video và vị trí để sau khi mở khóa nạp lại đúng chỗ; [userPaused] giữ nguyên nên video
     * người dùng đã dừng vẫn nằm chờ.
     */
    fun onAppLocked() {
        // Khung xem trước là nội dung video: xóa hết khi khóa.
        seekPreview.clear()
        val id = loadedId
        shortsLog.i { "[Short] app bị khóa: dừng player, bỏ nguồn và xóa link ký (đang nạp=${id != null}, vị trí=${player.currentPosition}ms)" }
        // Khóa lần hai trước khi video kịp nạp lại thì loadedId đang null: giữ vị trí đã lưu ở lần khóa trước thay vì ghi đè bằng null.
        lockedResume = id?.let { it to player.currentPosition } ?: lockedResume
        player.pause()
        player.stop()
        player.clearMediaItems()
        streamUrls.clear()
        loadedId = null
        renderedItemId = null
    }

    /** Vị trí cần nạp lại cho [itemId] nếu nó đang phát lúc app bị khóa; trả một lần rồi xóa. */
    fun takeLockedResume(itemId: String): Long? {
        val saved = lockedResume ?: return null
        lockedResume = null
        return saved.second.takeIf { saved.first == itemId }
    }

    /**
     * Đổi số lần phát (CD-14); null là lặp mãi. Áp dụng ngay cho video đang nạp: đã đủ số lần thì phát hết lượt hiện tại rồi dừng ở cuối.
     * Không đặt tên `setPlayLimit` để khỏi trùng setter của thuộc tính.
     */
    fun applyPlayLimit(limit: Int?) {
        if (limit == playLimit) return
        shortsLog.i { "[Short][Repeat] số lần phát: ${playLimit ?: "mãi"} → ${limit ?: "mãi"} (đã xong $completedPlays)" }
        playLimit = limit
        updateRepeatMode()
    }

    /** Lượt cuối thì tắt lặp để video dừng ở khung hình cuối (ENDED), không nháy về khung hình đầu trước khi chuyển video. */
    private fun updateRepeatMode() {
        val limit = playLimit
        val lastPlay = limit != null && completedPlays + 1 >= limit
        val mode = if (lastPlay) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        if (player.repeatMode != mode) player.repeatMode = mode
    }

    /** Video đang dừng ở cuối nhưng không còn chỗ để chuyển (thành video cuối danh sách, hoặc vừa đổi sang lặp mãi): phát lại từ đầu. */
    fun replayFromStart() {
        shortsLog.i { "[Short][Repeat] đang ở cuối mà không chuyển video, phát lại từ đầu" }
        player.seekTo(0L)
        if (!userPaused) player.play()
    }

    /** Chạm một lần để tạm dừng/phát tiếp (SV-06). */
    fun togglePlay() {
        if (player.playWhenReady) {
            player.pause()
            userPaused = true
        } else {
            // Dừng ở cuối (vd. đang tạm dừng mà tua tới cuối) thì play() không có tác dụng: phát lại từ đầu.
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            player.play()
            userPaused = false
        }
        shortsLog.i { "[Short] chạm đổi trạng thái: tạm dừng bởi người dùng=$userPaused vị trí=${player.currentPosition}ms" }
    }

    /** Tạm dừng do vòng đời (đổi tab, xuống nền, bị khóa; SV-11): không đặt [userPaused] để quay lại thì tự phát tiếp. */
    fun pause() {
        shortsLog.d { "[Short] tạm dừng theo vòng đời, vị trí=${player.currentPosition}ms người dùng đã dừng=$userPaused" }
        player.pause()
    }

    /** Phát tiếp sau khi quay lại, trừ khi người dùng đã tạm dừng hoặc video đang lỗi. */
    fun resume() {
        val can = !userPaused && loadedId != null && failure == null
        shortsLog.d { "[Short] phát tiếp theo vòng đời: được phép=$can (người dùng dừng=$userPaused, đã nạp=${loadedId != null}, lỗi=$failure)" }
        if (can) player.play()
    }

    /**
     * Tua tới [targetMs] (thanh tua, SV-07). Không đổi trạng thái phát/dừng: đang chạy thì kéo xong vẫn chạy, đang dừng thì vẫn dừng. Không lưu
     * vị trí xem (SV-12).
     */
    fun seekTo(targetMs: Long) {
        val limit = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val target = targetMs.coerceIn(0L, limit)
        shortsLog.i {
            "[Short][Seek] tua tới ${target}ms / ${durationMs}ms từ ${player.currentPosition}ms " +
                "(đang phát=${player.isPlaying}, người dùng dừng=$userPaused)"
        }
        player.seekTo(target)
        refreshProgress()
    }

    /** Video đang nạp, để lấy khung xem trước khi kéo thanh tua ([previewAt]). */
    private var previewTarget: SeekPreviewTarget? = null

    /** Khung hình ở vị trí đang kéo (SV-07, ADR-0032); null khi không kéo hoặc chưa có. */
    val previewFrame: StateFlow<Bitmap?> = seekPreview.frame

    /** Đang kéo thanh tua tới [positionMs]: chỉ lấy khung xem trước, player vẫn phát tiếp chỗ cũ. */
    fun previewAt(positionMs: Long) {
        previewTarget?.let { seekPreview.show(it, positionMs, durationMs) }
    }

    /** Hết lần kéo (nhả tay, bị hủy, thanh rời màn). Gọi thừa cũng không sao. */
    fun endPreview() = seekPreview.hide()

    /** Thanh tua rời màn (đổi video, đổi tab): bỏ luôn các ảnh đã giữ, player thì còn sống tiếp. */
    fun clearPreview() = seekPreview.clear()

    /** Thử lại sau lỗi (lỗi chung, hoặc có mạng lại ở SV-14). Giữ nguyên vị trí đang dừng. */
    fun retry() {
        shortsLog.i { "[Short] thử lại sau lỗi $failure, vị trí=${player.currentPosition}ms" }
        failure = null
        failedItemId = null
        fallbackToPlainSource()
        player.prepare()
        player.play()
        userPaused = false
    }

    /** Đọc lại vị trí, buffer và thời lượng; giao diện gọi theo nhịp ngắn. */
    fun refreshProgress() {
        positionMs = player.currentPosition
        bufferedPositionMs = player.bufferedPosition
        val duration = player.duration
        if (duration != C.TIME_UNSET && duration > 0L) durationMs = duration
    }

    fun release() {
        shortsLog.i { "[Short] nhả player ở vị trí=${player.currentPosition}ms" }
        seekPreview.release()
        player.removeListener(this)
        player.release()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        shortsLog.d { "[Short] đang phát=$isPlaying" }
        this.isPlaying = isPlaying
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        shortsLog.d {
            "[Short] trạng thái ${stateName(playbackState)} vị trí=${player.currentPosition}ms đệm=${player.bufferedPosition}ms " +
                "sau ${SystemClock.elapsedRealtime() - loadStartedAt}ms kể từ lúc nạp"
        }
        this.playbackState = playbackState
        if (playbackState == Player.STATE_READY) failure = null
        endedItemId = if (playbackState == Player.STATE_ENDED) player.currentMediaItem?.mediaId else null
        refreshProgress()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        completedPlays++
        shortsLog.d { "[Short][Repeat] hết lượt $completedPlays / ${playLimit ?: "mãi"}" }
        updateRepeatMode()
    }

    private fun stateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "?$state"
    }

    override fun onPlayerError(error: PlaybackException) {
        val classified = error.toFailure()
        val decoderName = error.failedDecoderName()
        shortsLog.e { "[Short] LỖI phát → $classified: ${error.describe()} bộ giải mã lỗi=$decoderName vị trí=${player.currentPosition}ms" }
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && decoderName != null) {
            val format = (error as? ExoPlaybackException)?.rendererFormat
            shortsLog.i { "[Decoder] ${decoders.describe(format)} chi tiết lỗi=${error.codecExceptionDetail()}" }
            if (retryWithOtherDecoder(decoderName, format)) return
        }
        failedItemId = player.currentMediaItem?.mediaId
        failure = classified
    }

    /**
     * Bộ giải mã [decoderName] chết giữa chừng (Dolby Vision 8.4 trên MediaTek): chặn nó rồi `prepare()` lại để Media3 chọn bộ tiếp theo,
     * giống `VideoPlayerController` của màn Xem video. False khi hết lượt thử hoặc không còn bộ nào khác (chặn bộ cuối làm Media3 bỏ
     * luôn track video và chỉ phát tiếng).
     */
    private fun retryWithOtherDecoder(decoderName: String, format: Format?): Boolean {
        if (decoderRetries >= ShortsConstants.MAX_DECODER_RETRIES ||
            !decoders.hasAlternative(format, decoderName) ||
            !decoders.block(decoderName)
        ) {
            return false
        }
        decoderRetries++
        shortsLog.w { "[Decoder] bộ $decoderName chết khi giải mã, chặn và phát lại bằng bộ khác (lần $decoderRetries)" }
        fallbackToPlainSource()
        player.prepare()
        return true
    }

    /**
     * Nguồn tải trước đã chọn track theo bộ giải mã lúc đó nên không đổi được sang bộ khác khi `prepare()` lại: thử lại hoặc đổi bộ giải mã thì mở lại bằng
     * `MediaItem` thường, giữ vị trí. Không làm gì nếu video đang nạp không dùng nguồn tải trước.
     */
    private fun fallbackToPlainSource() {
        val item = plainItem ?: return
        if (!usingPreloaded) return
        usingPreloaded = false
        shortsLog.i { "[Short] bỏ nguồn tải trước, mở lại bằng nguồn thường ở ${player.currentPosition}ms" }
        player.setMediaItem(item, player.currentPosition)
    }

    override fun onTracksChanged(tracks: Tracks) {
        // Có track video mà không bộ giải mã nào nhận: ExoPlayer bỏ track và chỉ phát tiếng. Báo "không hỗ trợ" thay vì màn đen có tiếng (SV-14).
        if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) {
            shortsLog.e { "[Short] track video không có bộ giải mã nào nhận, dừng thay vì phát mỗi tiếng" }
            player.pause()
            failedItemId = player.currentMediaItem?.mediaId
            failure = PlayerFailure.Unsupported
        }
    }

    override fun onRenderedFirstFrame() {
        renderedItemId = player.currentMediaItem?.mediaId
        shortsLog.i {
            "[Short] đã vẽ khung hình đầu id=${renderedItemId?.takeLast(ID_LOG_LENGTH)} sau ${SystemClock.elapsedRealtime() - loadStartedAt}ms kể từ lúc nạp " +
                "(nguồn=${if (usingPreloaded) "ram" else "thường"})"
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        shortsLog.d { "[Short] kích thước video ${videoSize.width}x${videoSize.height} pixelRatio=${videoSize.pixelWidthHeightRatio}" }
        videoAspect = if (videoSize.width > 0 && videoSize.height > 0) {
            videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
        } else {
            0f
        }
    }

    private companion object {
        /** Id Graph dài; log chỉ ghi chừng này ký tự cuối (cùng quy ước với `:core:media`). */
        const val ID_LOG_LENGTH = 8
    }
}
