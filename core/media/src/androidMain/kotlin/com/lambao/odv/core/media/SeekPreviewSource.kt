@file:androidx.annotation.OptIn(UnstableApi::class)

package com.lambao.odv.core.media

import android.media.MediaDataSource
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlin.math.min

/**
 * Cho `MediaMetadataRetriever` đọc video qua đúng chuỗi nguồn dữ liệu và khóa cache của player (ADR-0032): đoạn đã xem lấy từ đĩa, đoạn chưa có thì
 * tải từ mạng và link hết hạn tự làm mới (VD-14). [source] chỉ đọc cache, không ghi, để không tranh vùng ghi với player đang phát.
 *
 * Đọc theo khối [MediaConstants.PREVIEW_CHUNK_BYTES] và giữ vài khối gần nhất: bộ tách của hệ thống đọc rất nhiều mẩu nhỏ, mỗi mẩu một request thì quá
 * chậm. Khối có độ dài xác định và luôn được đọc hết nên kết nối HTTP dùng lại được cho khối sau.
 *
 * Hệ thống gọi [readAt] từ luồng riêng của nó. Lỗi đọc **không** ném ra ngoài mà trả -1: ngoại lệ thoát khỏi đây bị nền tảng in ra logcat kèm message có
 * thể chứa link ký (CH-06), và làm hỏng luôn cả phiên. Nơi gọi biết có lỗi qua [readFailed].
 */
internal class SeekPreviewSource(
    private val source: DataSource,
    private val target: SeekPreviewTarget,
) : MediaDataSource() {

    /** Khối theo số thứ tự, thứ tự truy cập (cũ nhất đứng đầu). Chỉ đụng tới trong [readAt], đã khóa. */
    private val chunks = LinkedHashMap<Long, ByteArray>(MediaConstants.PREVIEW_CHUNK_COUNT, 0.75f, true)

    @Volatile
    private var closed = false

    /** Từng có lần đọc lỗi (mất mạng, link lỗi): khung không lấy được lúc đó không có nghĩa là máy không giải mã được video. */
    @Volatile
    var readFailed = false
        private set

    override fun getSize(): Long = target.sizeBytes

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (closed || position < 0L || position >= target.sizeBytes) return END
        val chunkSize = MediaConstants.PREVIEW_CHUNK_BYTES
        val chunk = chunkAt(position / chunkSize) ?: return END
        val from = (position % chunkSize).toInt()
        if (from >= chunk.size) return END
        // Trả ít hơn yêu cầu khi chạm hết khối là hợp lệ: hệ thống tự gọi tiếp phần còn lại.
        val count = min(size, chunk.size - from)
        chunk.copyInto(buffer, offset, from, from + count)
        return count
    }

    private fun chunkAt(index: Long): ByteArray? {
        chunks[index]?.let { return it }
        val loaded = try {
            load(index)
        } catch (e: Exception) {
            readFailed = true
            // Chỉ tên lớp: message của lỗi mạng có thể chứa link ký (CH-06).
            mediaLog.w { "[Preview] id=${target.itemId.shortId()} đọc khối $index lỗi: ${e.javaClass.simpleName}" }
            return null
        }
        // Máy chủ ngắt sớm mà không báo lỗi: coi là lỗi mạng và không giữ khối cụt, nếu không nó bị hiểu là hết tệp mãi.
        if (loaded == null) {
            readFailed = true
            mediaLog.w { "[Preview] id=${target.itemId.shortId()} khối $index bị ngắt giữa chừng" }
            return null
        }
        chunks[index] = loaded
        if (chunks.size > MediaConstants.PREVIEW_CHUNK_COUNT) chunks.remove(chunks.keys.first())
        return loaded
    }

    /** Null khi nhận được ít hơn độ dài đã yêu cầu. */
    private fun load(index: Long): ByteArray? {
        val start = index * MediaConstants.PREVIEW_CHUNK_BYTES
        val length = min(MediaConstants.PREVIEW_CHUNK_BYTES.toLong(), target.sizeBytes - start).toInt()
        val spec = DataSpec.Builder()
            .setUri(streamUri(target.itemId))
            .setKey(target.cacheKey)
            .setPosition(start)
            .setLength(length.toLong())
            .build()
        val bytes = ByteArray(length)
        var filled = 0
        try {
            source.open(spec)
            while (filled < length) {
                val read = source.read(bytes, filled, length - filled)
                if (read == C.RESULT_END_OF_INPUT) break
                filled += read
            }
        } finally {
            source.close()
        }
        return bytes.takeIf { filled == length }
    }

    /** Các lần đọc sau trả về ngay. Không khóa: nếu một khối đang tải dở thì nó tự kết thúc (có timeout của HTTP), không bắt nơi gọi phải chờ. */
    override fun close() {
        closed = true
    }

    private companion object {
        const val END = -1
    }
}
