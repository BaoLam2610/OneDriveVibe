package com.lambao.odv.core.domain.model

/** Mức dùng dung lượng OneDrive của một tài khoản (TA-13). */
enum class StorageLevel { Normal, NearlyFull, Full, Exceeded }

/**
 * Dung lượng OneDrive của một tài khoản, byte (TA-13). **Chỉ để hiển thị** ở Cài đặt (KN-12): app chỉ đọc nên hết hay vượt dung lượng
 * không chặn thao tác nào. Dựng bằng [of] để [totalBytes] luôn dương.
 */
data class StorageQuota(
    val usedBytes: Long,
    val totalBytes: Long,
) {
    /** Tỉ lệ đã dùng; lớn hơn 1 khi vượt mức. */
    val fraction: Float get() = (usedBytes.toDouble() / totalBytes).toFloat()

    /** Số byte vượt quá mức cho phép; 0 khi chưa vượt. */
    val overBytes: Long get() = (usedBytes - totalBytes).coerceAtLeast(0)

    /** Tính theo tỉ lệ chứ không dùng `quota.state` của Graph, để ngưỡng rõ ràng và khớp với con số đang hiện. */
    val level: StorageLevel
        get() = when {
            usedBytes > totalBytes -> StorageLevel.Exceeded
            usedBytes == totalBytes -> StorageLevel.Full
            usedBytes.toDouble() / totalBytes >= NEARLY_FULL_RATIO -> StorageLevel.NearlyFull
            else -> StorageLevel.Normal
        }

    companion object {
        /** Từ 90% là "sắp hết" (người dùng chốt 2026-12-31). */
        private const val NEARLY_FULL_RATIO = 0.9

        /** Null khi Graph trả thiếu trường hoặc giá trị không dùng được (vd. `total = 0`): khi đó không hiện dung lượng. */
        fun of(usedBytes: Long?, totalBytes: Long?): StorageQuota? =
            if (usedBytes == null || totalBytes == null || usedBytes < 0 || totalBytes <= 0) null else StorageQuota(usedBytes, totalBytes)
    }
}
