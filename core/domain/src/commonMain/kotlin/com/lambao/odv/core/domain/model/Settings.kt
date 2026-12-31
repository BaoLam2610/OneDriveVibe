package com.lambao.odv.core.domain.model

/** Giao diện Sáng/Tối (CD, mục Hiển thị). [System] theo cài đặt máy. */
enum class ThemeMode { System, Light, Dark }

/** Ngôn ngữ của app (CD-10). [System] theo máy; máy dùng ngôn ngữ khác VI/EN thì app hiện Tiếng Việt. */
enum class AppLanguage { System, Vietnamese, English }

/**
 * Phần dùng chung của kết nối, hiển thị ở nhóm "Tài khoản và kết nối" của Cài đặt (CD, mục 3.8, TA-09). Tenant ID và Client ID đã che bớt
 * (vd. `a1b2••••9f0e`), **không bao giờ chứa Client Secret**. Danh sách tài khoản và thời điểm đồng bộ của từng tài khoản nằm ở
 * `AccountStatus` (từ khi có nhiều tài khoản, ADR-0030).
 *
 * [toString] che toàn bộ (CH-06); đừng bỏ override này.
 */
data class ConnectionInfo(
    val tenantIdMasked: String,
    val clientIdMasked: String,
) {
    override fun toString(): String = "ConnectionInfo(***)"
}

/** Kiểu đọc PDF (PD-02, CD mục PDF): cuộn dọc liên tục hoặc lật trang ngang. Mặc định [Vertical]. */
enum class PdfReadingStyle { Vertical, Horizontal }

/**
 * Việc xảy ra khi video ở tab Short phát hết (CD-14, SV-05): lặp mãi, hoặc phát đủ [playLimit] lần rồi sang video kế tiếp. [playLimit] là
 * **tổng** số lần phát, tính cả lần đầu; null là không giới hạn. Mặc định [Forever].
 */
enum class ShortRepeat(val playLimit: Int?) {
    Forever(null),
    Once(1),
    Twice(2),
    Thrice(3),
}

/**
 * Các lựa chọn cố định của nhóm Video trong Cài đặt (CD mục Video). Nằm ở domain vì cả Cài đặt (liệt kê lựa chọn) lẫn màn xem
 * video (đọc giá trị) cùng dùng, và luật "chỉ nhận giá trị nằm trong danh sách" thuộc về nghiệp vụ.
 */
object VideoSettingOptions {
    /** Bước tua khi chạm đúp (giây). */
    val SEEK_STEPS: List<Int> = listOf(5, 10, 15)
    const val DEFAULT_SEEK_STEP = 10

    /** Tốc độ phát (VD-05); cũng là danh sách ở bảng Tốc độ của màn xem. */
    val SPEEDS: List<Float> = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    const val DEFAULT_SPEED = 1f

    /** Thời lượng tối đa của video vào tab Short, phút (CD-13): thanh trượt 3 đến 10, bước 1. */
    const val SHORT_MIN_MINUTES = 3
    const val SHORT_MAX_MINUTES = 10
    const val DEFAULT_SHORT_MINUTES = 3
}
