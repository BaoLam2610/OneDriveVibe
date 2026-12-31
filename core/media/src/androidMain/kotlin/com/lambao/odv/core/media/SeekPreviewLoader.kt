@file:androidx.annotation.OptIn(UnstableApi::class)

package com.lambao.odv.core.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.lambao.odv.core.common.dispatcher.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.roundToInt

/** Video cần khung xem trước. [cacheKey] là khóa của cache video chung ([videoCacheKey]). */
data class SeekPreviewTarget(
    val itemId: String,
    val cacheKey: String,
    val sizeBytes: Long,
)

/**
 * Lấy khung hình nhỏ ở vị trí đang kéo trên thanh tua (VD-02, SV-07, ADR-0032), trong lúc player chính vẫn phát bình thường. OneDrive không có sẵn dải
 * ảnh xem trước như YouTube nên app tự giải mã từng khung bằng `MediaMetadataRetriever`, đọc qua [SeekPreviewSource].
 *
 * Mỗi lần kéo là một phiên: [show] mở ở lần gọi đầu rồi chỉ đổi vị trí cần lấy, [hide] đóng. Vị trí mới đè vị trí cũ nên kéo nhanh không dồn việc.
 * Mỗi vị trí lấy hai lượt: khung khóa gần nhất (nhanh), rồi khi ngón tay dừng một chút thì đúng khung ở thời điểm đó.
 *
 * Mọi hàm công khai gọi trên luồng chính; việc chặn luồng chạy ở `dispatchers.io`. Ảnh chỉ giữ trong RAM và do chủ player xóa bằng [clear] khi app bị khóa
 * (CH-03). Không lấy được ảnh thì [frame] là null và giao diện chỉ hiện thời gian; không bao giờ ảnh hưởng việc phát.
 */
class SeekPreviewLoader internal constructor(
    private val sources: DataSource.Factory,
    private val dispatchers: DispatcherProvider,
) {
    /** Một lần kéo. [wanted] là vị trí cần lấy khung (mili giây). */
    private class Session(val target: SeekPreviewTarget, positionMs: Long) {
        val wanted = MutableStateFlow(positionMs)
        var job: Job? = null

        /** Đã kết thúc lần kéo: lỗi xảy ra sau đó là do mình đóng nguồn, không nói lên gì về video. */
        @Volatile
        var closed = false
            private set

        @Volatile
        private var source: SeekPreviewSource? = null

        fun attach(opened: SeekPreviewSource) {
            source = opened
            // close() có thể đã chạy ngay trước khi gắn.
            if (closed) opened.close()
        }

        /**
         * Hủy coroutine không ngắt được lời gọi đang chặn của `MediaMetadataRetriever`; đóng nguồn thì mọi lần đọc sau đó trả về ngay, nên nó kết thúc sau
         * tối đa một khối đang tải dở thay vì tải tiếp cả đoạn video (giành mạng với player, hoặc đọc tiếp khi app đã khóa).
         */
        fun close() {
            closed = true
            source?.close()
            job?.cancel()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)

    /** Hai lần kéo sát nhau: lần sau chờ lần trước nhả bộ giải mã, không bao giờ mượn hai bộ cùng lúc. */
    private val decoding = Mutex()

    /** Giữ [session] và [frame] khớp nhau: phiên đã đóng không được ghi ảnh muộn vào [frame]. */
    private val lock = Any()
    private var session: Session? = null

    private var cachedKey: String? = null
    private var cached = newCache()

    /** Video mà máy không giải mã được để làm ảnh xem trước: không thử lại ở mỗi lần kéo. */
    @Volatile
    private var unsupportedKey: String? = null

    /** Số lần liên tiếp không giải mã được khung nào của video [cachedKey], tính qua nhiều lần kéo. */
    @Volatile
    private var failures = 0

    private val _frame = MutableStateFlow<Bitmap?>(null)

    /** Khung hình của vị trí đang kéo; null khi không kéo, chưa có hoặc không lấy được. */
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()

    /** Đang kéo tới [positionMs] của video [target] dài [durationMs]. */
    fun show(target: SeekPreviewTarget, positionMs: Long, durationMs: Long) {
        if (target.sizeBytes <= 0L || durationMs <= 0L || target.cacheKey == unsupportedKey) return
        val current = session
        if (current != null && current.target == target) {
            current.wanted.value = positionMs
            return
        }
        hide()
        if (cachedKey != target.cacheKey) {
            cachedKey = target.cacheKey
            cached = newCache()
            failures = 0
        }
        val opened = Session(target, positionMs)
        val frames = cached
        synchronized(lock) { session = opened }
        opened.job = scope.launch {
            // Chạm nhanh để tua (hoặc TalkBack) kết thúc trước mốc này: không mở kết nối và bộ giải mã cho một ảnh không ai kịp thấy.
            delay(MediaConstants.PREVIEW_OPEN_DELAY_MS)
            decoding.withLock { runSession(opened, frames, stepFor(durationMs)) }
        }
    }

    /** Kết thúc lần kéo: đóng kết nối và nhả bộ giải mã. Các ảnh đã lấy vẫn giữ để kéo lại không phải giải mã lại. */
    fun hide() {
        val closing = synchronized(lock) {
            _frame.value = null
            session.also { session = null }
        }
        closing?.close()
    }

    /** Như [hide] và quên luôn các ảnh đã giữ (app bị khóa theo CH-03, đổi video, rời màn). */
    fun clear() {
        hide()
        cachedKey = null
        cached = newCache()
    }

    /** Player bị nhả: không dùng lại được nữa. */
    fun release() {
        clear()
        scope.cancel()
    }

    private suspend fun runSession(session: Session, frames: LruCache<Long, Bitmap>, stepMs: Long) {
        val id = session.target.itemId.shortId()
        val startedAt = SystemClock.elapsedRealtime()
        val source = SeekPreviewSource(sources.createDataSource(), session.target)
        session.attach(source)
        currentCoroutineContext().ensureActive()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(source)
            currentCoroutineContext().ensureActive()
            val size = frameSize(retriever) ?: run {
                markUnsupported(session, source)
                mediaLog.w { "[Preview] id=$id không có ảnh xem trước: video quá lớn hoặc không rõ kích thước (lỗi đọc=${source.readFailed})" }
                return
            }
            mediaLog.i { "[Preview] id=$id mở sau ${SystemClock.elapsedRealtime() - startedAt}ms, ảnh ${size.width}x${size.height}, bước ${stepMs}ms" }
            loop(session, frames, stepMs, retriever, source, size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            // Ảnh xem trước chỉ là phần thêm: thiếu bộ nhớ thì bỏ, không để làm sập app.
            mediaLog.w { "[Preview] id=$id hết bộ nhớ, bỏ ảnh xem trước của lần kéo này" }
            publish(session, null)
        } catch (e: Exception) {
            // Chỉ ghi tên lớp lỗi (CH-06). Phiên đã đóng thì lỗi là do nguồn bị đóng giữa chừng, bình thường.
            if (!session.closed) mediaLog.w { "[Preview] id=$id lỗi: ${e.javaClass.simpleName}" }
            markUnsupported(session, source)
            publish(session, null)
        } finally {
            source.close()
            runCatching { retriever.release() }
        }
    }

    /** Không mở hoặc không giải mã được mà không phải do mạng hay do phiên đã đóng: thôi thử video này. */
    private fun markUnsupported(session: Session, source: SeekPreviewSource) {
        if (!session.closed && !source.readFailed) unsupportedKey = session.target.cacheKey
    }

    private suspend fun loop(
        session: Session,
        frames: LruCache<Long, Bitmap>,
        stepMs: Long,
        retriever: MediaMetadataRetriever,
        source: SeekPreviewSource,
        size: FrameSize,
    ) {
        val id = session.target.itemId.shortId()
        // Khung chính xác phải giải mã từ khung khóa tới đúng chỗ; video có khung khóa thưa hoặc 4K thì quá lâu và chặn vị trí kế tiếp: thôi lấy.
        var exactEnabled = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val wanted = session.wanted.value
            val bucket = wanted / stepMs
            val known = frames.get(bucket)
            val quick = known ?: withStaleGuard(session) {
                retriever.frameAt(wanted, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size)
            }
            currentCoroutineContext().ensureActive()
            publish(session, quick)
            if (quick == null) {
                failures++
                mediaLog.w { "[Preview] id=$id không lấy được khung ở ${wanted}ms (lần $failures, lỗi đọc=${source.readFailed})" }
                if (failures >= MediaConstants.PREVIEW_MAX_FAILURES && !source.readFailed) {
                    markUnsupported(session, source)
                    return
                }
            } else {
                failures = 0
                if (known == null) frames.put(bucket, quick)
            }
            // Ngón tay còn di chuyển thì đi tiếp ngay tới vị trí mới; dừng một chút mới lấy đúng khung.
            val moved = withTimeoutOrNull(MediaConstants.PREVIEW_SETTLE_MS) { session.wanted.first { it != wanted } } != null
            if (moved) continue
            if (exactEnabled && quick != null) {
                val exactAt = SystemClock.elapsedRealtime()
                // Ảnh đang hiện vẫn đúng cho tới khi ngón tay đi tiếp; từ lúc đó mới tính là ảnh cũ.
                val exact = withStaleGuard(session, onlyAfterMoveFrom = wanted) {
                    retriever.frameAt(wanted, MediaMetadataRetriever.OPTION_CLOSEST, size)
                }
                val took = SystemClock.elapsedRealtime() - exactAt
                currentCoroutineContext().ensureActive()
                mediaLog.d { "[Preview] id=$id khung chính xác ở ${wanted}ms sau ${took}ms, có ảnh=${exact != null}" }
                if (took > MediaConstants.PREVIEW_EXACT_BUDGET_MS) exactEnabled = false
                // Ngón tay đã đi chỗ khác trong lúc giải mã thì bỏ, vòng sau lấy vị trí mới.
                if (exact != null && session.wanted.value == wanted) publish(session, exact)
            }
            session.wanted.first { it != wanted }
        }
    }

    /**
     * Chạy [load] (chặn luồng, có thể chờ mạng). Quá [MediaConstants.PREVIEW_STALE_MS] chưa xong thì gỡ ảnh cũ đang hiện, để không treo hình của một
     * thời điểm khác bên cạnh thời gian mới. Có [onlyAfterMoveFrom] thì chỉ bắt đầu tính khi ngón tay rời vị trí đó.
     */
    private suspend fun withStaleGuard(
        session: Session,
        onlyAfterMoveFrom: Long? = null,
        load: () -> Bitmap?,
    ): Bitmap? = coroutineScope {
        val guard = launch {
            if (onlyAfterMoveFrom != null) session.wanted.first { it != onlyAfterMoveFrom }
            delay(MediaConstants.PREVIEW_STALE_MS)
            publish(session, null)
        }
        try {
            load()
        } finally {
            guard.cancelAndJoin()
        }
    }

    private fun publish(from: Session, bitmap: Bitmap?) {
        synchronized(lock) { if (session === from) _frame.value = bitmap }
    }

    private class FrameSize(val width: Int, val height: Int, val shrinks: Boolean)

    /** Cỡ ảnh sau khi xoay đúng hướng xem, cạnh dài [MediaConstants.PREVIEW_MAX_EDGE_PX]; null nếu không rõ cỡ hoặc quá lớn (như poster, ADR-0027). */
    private fun frameSize(retriever: MediaMetadataRetriever): FrameSize? {
        fun read(key: Int): Int = retriever.extractMetadata(key)?.toIntOrNull() ?: 0
        val width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        if (width <= 0 || height <= 0 || width.toLong() * height > MediaConstants.PREVIEW_MAX_SOURCE_PIXELS) return null
        val sideways = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        val shownWidth = if (sideways) height else width
        val shownHeight = if (sideways) width else height
        val scale = MediaConstants.PREVIEW_MAX_EDGE_PX.toFloat() / max(shownWidth, shownHeight)
        if (scale >= 1f) return FrameSize(shownWidth, shownHeight, shrinks = false)
        return FrameSize(
            width = (shownWidth * scale).roundToInt().coerceAtLeast(1),
            height = (shownHeight * scale).roundToInt().coerceAtLeast(1),
            shrinks = true,
        )
    }

    private fun MediaMetadataRetriever.frameAt(positionMs: Long, option: Int, size: FrameSize): Bitmap? {
        val timeUs = positionMs * 1000L
        if (!size.shrinks) return getFrameAtTime(timeUs, option)
        // API 27+ thu nhỏ ngay khi giải mã, không dựng ảnh đầy đủ (4K ≈ 33 MB) cho mỗi vị trí kéo.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) return getScaledFrameAtTime(timeUs, option, size.width, size.height)
        val full = getFrameAtTime(timeUs, option) ?: return null
        val scaled = Bitmap.createScaledBitmap(full, size.width, size.height, true)
        if (scaled !== full) full.recycle()
        return scaled
    }

    /** Khoảng thời gian dùng chung một ảnh nhanh: một phần trăm video, để kéo qua lại không giải mã lại từng mili giây. */
    private fun stepFor(durationMs: Long): Long =
        (durationMs / 100L).coerceIn(MediaConstants.PREVIEW_MIN_STEP_MS, MediaConstants.PREVIEW_MAX_STEP_MS)

    private fun newCache() = object : LruCache<Long, Bitmap>(MediaConstants.PREVIEW_CACHE_BYTES) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount
    }
}
