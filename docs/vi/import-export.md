# Nhập và xuất { #import-export }

Mở **Cài đặt → Kiểm soát dữ liệu** để chuyển hoặc sao lưu dữ liệu của Agora.

## Agora Lưu trữ { #agora-archives }

Tệp `.agora` là một kho lưu trữ zip được tạo phiên bản (hiện có định dạng phiên bản 6). Tùy thuộc vào các danh mục đã chọn, nó có thể chứa:

- hội thoại, chạy, tin nhắn, nhiệm vụ, vòng lặp và dữ liệu đồ thị liên quan;
- tệp đính kèm, phương tiện công cụ và phương tiện soạn thảo;
- trí nhớ hoạt động, ký ức đã lưu và kỹ năng;
- lời nhắc hệ thống;
- cài đặt ứng dụng và phông chữ tùy chỉnh đã nhập;
- khóa API của nhà cung cấp và các bí mật khác, chỉ khi được chọn rõ ràng.

!!! warning "Bảo vệ kho lưu trữ có chứa bí mật"
    Bí mật được bao gồm được lưu trữ không được mã hóa bên trong kho lưu trữ. Lưu trữ và chuyển tệp đó một cách cẩn thận như thông tin ban đầu.

Trước khi nhập gốc, Agora tải bản xem trước và liệt kê các danh mục hiện có. Chọn **Gộp**, **Thay thế** hoặc **Bỏ qua** độc lập cho các cuộc hội thoại, bộ nhớ, lời nhắc hệ thống, cài đặt và khóa API. Phiên bản lưu trữ Ứng dụng đã cài đặt không hỗ trợ hiển thị lỗi và vô hiệu hóa xác nhận nhập.

Tải, nhập và xuất bản xem trước gốc Sử dụng các hộp thoại tiến độ vòng tròn không thể hủy bỏ được gắn nhãn **Đang tải…**, **Đang nhập…** và **Đang xuất…** tương ứng.

## ChatGPT và Claude nhập khẩu { #chatgpt-and-claude-imports }

ChatGPT và Claude file zip xuất có thể được nhập trực tiếp. Xem trước khi xuất và chọn cuộc hội thoại để nhập.

- **Gộp** Giữ các cuộc hội thoại hiện có khác và nhập các cuộc hội thoại đã chọn.
- **Thay thế** Xóa tất cả các cuộc hội thoại hiện có và chỉ giữ lại các cuộc hội thoại đã nhập đã chọn. Agora cho thấy xác nhận phá hoại thứ hai trước khi nó bắt đầu.

Các lần nhập này sử dụng hộp thoại tiến trình tuyến tính dựa trên tỷ lệ phần trăm không thể hủy bỏ. Bản ghi đính kèm Claude có thể chứa siêu dữ liệu mà không có byte tệp đính kèm ban đầu, tùy thuộc vào việc xuất nguồn.

## Tự động sao lưu { #automatic-backup }

WorkManager có thể tạo các bản sao lưu định kỳ với một điểm đến đã chọn, lịch trình, bộ danh mục và chính sách lưu giữ. Lập lịch nền Android là nỗ lực tốt nhất; Chính sách pin và truy cập lưu trữ có thể ảnh hưởng đến thời gian.

Xem [Quyền riêng tư và bảo mật](privacy.md).
