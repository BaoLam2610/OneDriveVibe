package com.lambao.odv.core.designsystem.format

import java.text.NumberFormat
import java.util.Locale

private val units = arrayOf("B", "KB", "MB", "GB", "TB")

/** Từ đây làm tròn một chữ số thập phân sẽ ra 1024, nên sang đơn vị kế: "1 TB" thay vì "1.024 GB". */
private const val NEXT_UNIT_FROM = 1023.95

actual fun odvFormatFileSize(bytes: Long, languageTag: String): String {
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    while (value >= NEXT_UNIT_FROM && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    // Locale do nơi gọi truyền vào (từ `odvLocale()`, CD-10); không dùng Locale.getDefault().
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag(languageTag)).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = if (unit == 0) 0 else 1
    }
    return "${format.format(value)} ${units[unit]}"
}
