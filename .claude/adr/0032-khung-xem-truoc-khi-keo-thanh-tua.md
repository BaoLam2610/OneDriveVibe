# ADR-0032: Khung xem trước khi kéo thanh tua bằng `MediaMetadataRetriever` đọc qua cache video

**Ngày**: 2026-12-31
**Trạng thái**: accepted
**Người quyết định**: LamBao (đề xuất bởi Claude)

## Bối cảnh
Từ Lát 8c, kéo thanh tua ở màn Xem video và tab Short làm chính player tua theo ngón tay (chế độ tua liên tục của Media3), cả màn video là ảnh xem trước. Người dùng muốn giống YouTube: video chính vẫn phát, một khung nhỏ hiện hình ở thời điểm đang kéo và bám theo con trỏ. OneDrive không có dải ảnh xem trước tạo sẵn nên app phải tự giải mã.

## Quyết định
1. `SeekPreviewLoader` (`:core:media`) lấy khung bằng `MediaMetadataRetriever`, mỗi lần kéo một phiên, vị trí mới đè vị trí cũ. Trước hết lấy khung khóa gần nhất, ngón tay dừng 200ms thì lấy đúng khung ở thời điểm đó. Tối đa một bộ giải mã phụ một lúc.
2. Dữ liệu đi qua `SeekPreviewSource` (`MediaDataSource`) dùng **cùng cache và link** với player: đoạn đã tải không tốn mạng, link hết hạn tự làm mới (VD-14). Chỉ đọc cache, không ghi.
3. Player chính không đổi trạng thái trong lúc kéo, chỉ tua khi nhả tay. Bỏ `setScrubbingModeEnabled` ở cả hai màn.
4. Ảnh chỉ trong RAM (trần 16 MB, của một video), không ghi đĩa, xóa khi đổi video, rời màn hoặc khóa app (CH-03).
5. Không lấy được ảnh thì chỉ hiện thời gian; không ảnh hưởng việc phát.

## Phương án đã cân nhắc
### Player chính tua theo ngón tay (cách cũ)
- Ưu: không cần bộ giải mã thứ hai, dùng được FFmpeg.
- Nhược: mất hình đang xem, phải tạm dừng. Người dùng yêu cầu đổi.
### ExoPlayer thứ hai cho khung nhỏ
- Ưu: dùng được FFmpeg (HEVC 10-bit).
- Nhược: giữ hai phiên giải mã và thêm bộ đệm suốt lúc kéo; ADR-0024 đã loại nhiều player.
### Tạo sẵn dải ảnh cho cả video
- Ưu: kéo tới đâu có ngay tới đó.
- Nhược: phải tải gần hết video trước, tốn mạng và pin.

## Hệ quả
### Tích cực
- Đang xem không bị gián đoạn; kéo nhầm thì không mất chỗ.
### Tiêu cực
- Đoạn chưa tải thì ảnh hiện chậm theo mạng, và tranh băng thông với video đang phát.
- Máy không tự giải mã được định dạng (vd HEVC 10-bit) thì không có ảnh, chỉ có thời gian.
### Rủi ro
- Bộ giải mã phụ chạy cạnh player: máy yếu có thể lỗi hoặc rớt khung. Lỗi giải mã hai lần liên tiếp thì thôi lấy ảnh cho video đó.
- `MediaMetadataRetriever` chặn luồng, không hủy được giữa chừng. Kết thúc lần kéo thì đóng nguồn đọc, nên nó dừng sau tối đa một khối đang tải; phiên cũ kẹt mạng thì phiên sau phải chờ tới hạn HTTP (15 giây).
