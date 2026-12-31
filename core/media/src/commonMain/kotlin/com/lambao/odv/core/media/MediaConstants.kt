package com.lambao.odv.core.media

import co.touchlab.kermit.Logger

/**
 * Hằng số của nền phát video dùng chung (ADR-0025), chuyển từ `PlayerConstants` của `:feature:player` khi tách `:core:media`.
 * [TAG] giữ nguyên "ODVPlayer" để tab Log của màn Debug (ADR-0012) vẫn lọc "Player" thấy trọn đường đi của một lần phát ở cả màn
 * Xem video lẫn tab Short. Quy tắc log (CH-06): không ghi link phát (chứa `tempauth`), không ghi `Authorization`, không ghi message
 * của ngoại lệ mạng; chỉ ghi mã, tên lớp ngoại lệ, kích thước, thời gian và id rút gọn.
 */
object MediaConstants {

    /** Thẻ log duy nhất của nền phát (cùng thẻ với `:feature:player`). */
    const val TAG = "ODVPlayer"

    // --- Nguồn dữ liệu (StreamDataSource) ---

    /** Địa chỉ ảo ExoPlayer thấy: `odv-video://item/{itemId}`. Link ký thật chỉ xuất hiện lúc mở kết nối. */
    const val STREAM_SCHEME = "odv-video"
    const val STREAM_AUTHORITY = "item"

    /**
     * Link ký của OneDrive sống khoảng 1 giờ (VD-14). Làm mới sớm hơn một chút (45 phút) để không phải chờ một lần thất bại
     * mới biết link hết hạn giữa lúc đang xem.
     */
    const val URL_TTL_MS = 45L * 60 * 1000

    /** Mã HTTP link hết hạn thường trả (onedrive-graph-api.md mục 9.2): lấy link mới rồi mở lại một lần (VD-14). */
    val EXPIRED_STATUSES: Set<Int> = setOf(401, 403)

    /** Mã HTTP cho tệp không còn. 401/403 không vào đây vì đã thử làm mới link. */
    val REMOVED_STATUSES: Set<Int> = setOf(404, 410)

    /** Mạng chậm hoặc CDN ì ạch thì 8 giây mặc định hay làm đứt kết nối oan; nới lên 15 giây. */
    const val HTTP_TIMEOUT_MS = 15_000

    /** Lấy link phát tối đa chừng này: Graph bị throttle thì `HttpRequestRetry` có thể chờ tới 60 giây và giữ luồng tải của ExoPlayer. */
    const val URL_FETCH_TIMEOUT_MS = 15_000L

    // --- Cache và buffer ---

    /** Thư mục cache video trong `cacheDir` (không sao lưu, CH-04). */
    const val CACHE_DIR_NAME = "video"

    // Trần dung lượng cache video không còn là hằng số: người dùng đặt ở Cài đặt (CD) và đọc qua CacheBudgetProvider (7d).

    /** Giữ lại chừng này đã phát phía sau để tua lùi ngắn không phải tải lại. */
    const val BACK_BUFFER_MS = 30_000

    /**
     * Tab Short chuẩn bị sẵn trong RAM chừng này mili giây đầu của video kế tiếp (nguồn đã mở, track đã chọn, mẫu đã tách; ADR-0028).
     * Chỉ video +1: mỗi video giữ thêm bộ nhớ, và video trước đã có phần đầu trong cache đĩa nhờ [VideoPreloader].
     */
    const val NEXT_PRELOAD_MS = 3_000L

    // --- Khung xem trước khi kéo thanh tua (SeekPreviewLoader, ADR-0032) ---

    /** Cạnh dài của ảnh xem trước (px): khung 160dp trên màn, đủ nét mà mỗi ảnh chỉ khoảng 0,3 MB. */
    const val PREVIEW_MAX_EDGE_PX = 360

    /** Trần RAM cho các ảnh đã lấy của một video (khoảng 50 ảnh). */
    const val PREVIEW_CACHE_BYTES = 16 * 1024 * 1024

    /** Trên cỡ này (hơi hơn 4K) thì không lấy ảnh xem trước, như poster của tab Short. */
    const val PREVIEW_MAX_SOURCE_PIXELS = 4096L * 2304L

    /** Đọc tệp theo khối cỡ này và giữ chừng này khối gần nhất (4 MB). */
    const val PREVIEW_CHUNK_BYTES = 256 * 1024
    const val PREVIEW_CHUNK_COUNT = 16

    /** Các vị trí kéo trong cùng một bước dùng chung một ảnh nhanh; bước là 1% video, chặn trong khoảng này. */
    const val PREVIEW_MIN_STEP_MS = 1_000L
    const val PREVIEW_MAX_STEP_MS = 10_000L

    /** Chạm giữ lâu hơn chừng này mới mở phiên lấy ảnh; chạm nhanh để tua thì không cần. */
    const val PREVIEW_OPEN_DELAY_MS = 120L

    /** Ngón tay dừng chừng này thì lấy đúng khung ở thời điểm đó thay cho khung khóa gần nhất. */
    const val PREVIEW_SETTLE_MS = 200L

    /** Lấy khung chính xác lâu hơn chừng này thì lần kéo đó chỉ dùng khung khóa. */
    const val PREVIEW_EXACT_BUDGET_MS = 1_500L

    /** Chờ ảnh mới quá chừng này thì gỡ ảnh của vị trí cũ, chỉ còn thời gian. */
    const val PREVIEW_STALE_MS = 600L

    /** Số lần liên tiếp không giải mã được (không phải do mạng) thì thôi lấy ảnh cho video đó. */
    const val PREVIEW_MAX_FAILURES = 2

    // --- Phân loại lỗi ---

    /** Số tầng nguyên nhân duyệt khi phân loại và ghi log một lỗi phát. */
    const val CAUSE_DEPTH = 8

    // --- Log ---

    /** Id Graph dài và khó đọc; log chỉ ghi chừng này ký tự đầu. */
    const val LOG_ID_LENGTH = 8
}

/** Logger của nền phát, gắn [MediaConstants.TAG]. */
internal val mediaLog: Logger = Logger.withTag(MediaConstants.TAG)

/** Id rút gọn để ghi log. */
// Lấy phần cuối: id OneDrive trong cùng một drive có tiền tố giống hệt nhau nên log cắt đầu không phân biệt được video.
internal fun String.shortId(): String = takeLast(MediaConstants.LOG_ID_LENGTH)
