package com.lambao.odv.core.database

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Dung lượng OneDrive của một tài khoản (TA-13), khóa là drive id. Đơn vị byte; [usedBytes] có thể lớn hơn [totalBytes].
 *
 * Tách khỏi `sync_state` vì việc đồng bộ ghi đè cả dòng `sync_state` sau mỗi trang delta, còn dung lượng chỉ được ghi một lần sau khi
 * đồng bộ xong. Không có dòng nghĩa là chưa biết dung lượng.
 */
@Entity(tableName = "account_quota")
data class AccountQuotaEntity(
    @PrimaryKey val accountId: String,
    val usedBytes: Long,
    val totalBytes: Long,
)
