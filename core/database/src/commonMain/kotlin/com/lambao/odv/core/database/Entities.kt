package com.lambao.odv.core.database

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Một mục của drive (thư mục hoặc tệp) đã đồng bộ về máy (DB-01). Chỉ lưu thứ UI cần; dung lượng drive nằm ở [AccountQuotaEntity] (TA-13).
 *
 * **`id` và `parentId` có tiền tố tài khoản** (`<drive id>|<id Graph>`, `ItemKey` ở domain, ADR-0030): id Graph chỉ duy nhất trong một
 * drive. [accountId] là drive id (cùng giá trị với tiền tố) để lọc theo phạm vi xem bằng chỉ mục thay vì so chuỗi.
 *
 * `parentId` là id cha theo Graph (đã có tiền tố). Mục ngay dưới gốc có `parentId` bằng [SyncStateEntity.rootId] của tài khoản đó;
 * không có khóa ngoại vì delta có thể gửi con trước cha. `nameKey` là tên đã hạ chữ thường và bỏ dấu (tìm kiếm DS-03, sắp xếp theo tên TM-05).
 * `scanId` là số lần quét đầy đủ **của tài khoản đó** đã ghi mục này: dùng để dọn mục không còn tồn tại sau khi quét lại vì `410` (DB-03).
 */
@Entity(
    tableName = "drive_item",
    // (mediaKind, sortDate) và sortDate phục vụ tab Thư viện (TV-01, TV-02): lọc theo loại rồi xếp theo ngày giảm dần.
    indices = [Index("parentId"), Index("nameKey"), Index("mediaKind", "sortDate"), Index("sortDate"), Index("accountId")],
)
data class DriveItemEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val parentId: String?,
    val name: String,
    val nameKey: String,
    val sizeBytes: Long,
    val isFolder: Boolean,
    /** Tên của `MediaKind` (`Image`, `Video`, `Pdf`); null cho thư mục và tệp không hỗ trợ. */
    val mediaKind: String?,
    val childCount: Int?,
    val durationMs: Long?,
    // Facet video cho bảng thông tin (VD-17, dùng được khi offline); null với mục không phải video hoặc Graph không trả.
    val videoWidth: Int?,
    val videoHeight: Int?,
    val videoFrameRate: Double?,
    val videoBitRate: Long?,
    val videoFourCc: String?,
    /** Epoch mili giây. */
    val modifiedAt: Long?,
    val cTag: String?,
    /** Epoch mili giây; ngày chụp (TV-02). */
    val takenAt: Long?,
    /** Epoch mili giây; ngày tạo tệp gốc, không có thì ngày tải lên (TV-02). */
    val createdAt: Long?,
    /** Epoch mili giây; ngày xếp và nhóm của Thư viện, tính sẵn khi đồng bộ (TV-02, `libraryDateOf`) để SQL sắp xếp bằng index. */
    val sortDate: Long,
    val scanId: Long,
)

/**
 * Trạng thái đồng bộ của **một tài khoản**: một dòng cho mỗi tài khoản, khóa là drive id (ADR-0030, DB-01).
 *
 * - `deltaLink`: mốc để lấy thay đổi lần sau (DB-02). Null cho tới khi quét đầy đủ xong lần đầu, và bị xóa khi gặp `410`.
 * - `pendingNextLink`: trang đang quét dở, ghi cùng transaction với dữ liệu của trang trước nên tắt app lúc nào cũng
 *   tiếp tục được (DB-04). Null khi không có lần quét nào dở.
 * - `scanId`: tăng mỗi lần bắt đầu quét đầy đủ từ `/root/delta`.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val accountId: String,
    /** Id của thư mục gốc drive, **đã có tiền tố tài khoản**. */
    val rootId: String? = null,
    val deltaLink: String? = null,
    val pendingNextLink: String? = null,
    val scanId: Long = 0,
    val scannedCount: Int = 0,
    val initialSyncDone: Boolean = false,
    /** Epoch mili giây. */
    val lastSyncedAt: Long? = null,
)

/** Số mục của một ngày trong Thư viện; [dayNumber] là số ngày từ 1970-01-01 theo độ lệch múi giờ đã truyền vào truy vấn. */
data class DayCount(
    val dayNumber: Long,
    val count: Int,
    /** Số video trong [count]. */
    val videoCount: Int,
)

/** Kết quả rút gọn để dựng đường dẫn cha cho kết quả tìm kiếm mà không kéo cả hàng. */
data class ItemRef(
    val id: String,
    val parentId: String?,
    val name: String,
)
