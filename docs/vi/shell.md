# Shell từ xa (Conch) { #remote-shell }

Mở **Cài đặt → Terminal** để cấu hình các thiết bị Conch hoặc SSH được sử dụng bởi các công cụ Agentic. Đặt cho mỗi thiết bị một tên duy nhất và chọn Lưu để tạo nó. Tên bỏ qua khoảng trắng xung quanh và trường hợp; `Local Sandbox` được dành riêng cho môi trường cách ly trên thiết bị. Không thể lưu tên trùng lặp. Để lại một trình soạn thảo mới mà không lưu tạo không có thiết bị.

## Conch { #conch }

Định cấu hình URL máy chủ, khóa API tùy chọn và chính sách xác nhận lệnh. Với khóa API, Agora lấy khóa công khai đã ký của máy chủ, lấy khóa chia sẻ phù du và gửi các yêu cầu AES-GCM đã được xác thực. Với một khóa trống, tải trọng ứng dụng là JSON đơn giản và tính bảo mật vận chuyển phụ thuộc vào HTTPS.

Các lệnh nền trước được tạo dưới dạng các công việc máy chủ bền vững và chờ đợi trong một khoảng thời gian giới hạn. Nếu thời gian chờ hết hạn, lệnh không bị giết hoặc phát lại: Agora trả về `job_id` có thể được kiểm tra, chờ đợi, dừng lại và xác nhận sau. Công cụ Conch cũng hỗ trợ đọc, ghi, chỉnh sửa, toàn cầu, grep và xem hình ảnh từ xa.

## Truyền tệp { #file-transfers }

`file_transfer` Sao chép một tệp nhị phân hoặc văn bản thông thường giữa môi trường cách ly cục bộ và thiết bị Conch, giữa hai thiết bị Conch hoặc đến một đường dẫn khác trên cùng một thiết bị. Chỉ định `source_server`, `source_path`, `destination_server` và `destination_path` một cách rõ ràng. Thiết bị SSH không được hỗ trợ. Nguồn được giữ lại, cha mẹ đích phải tồn tại và các tệp được giới hạn ở 1 gib.

ghi đè mặc định thành false. Agora xác minh nguồn trước khi tải lên, sau đó xác minh tệp dàn đích riêng tư trước khi xuất bản nó một cách nguyên tử. hệ thống tệp không có hoạt động thay thế hoặc thay thế nguyên tử bắt buộc không thành công một cách rõ ràng. Kết quả chứa tên máy chủ, đường dẫn, số byte và cả hai hàm băm SHA-256; byte tệp không nhập ngữ cảnh mô hình. áp dụng các quy tắc xác nhận điểm đến hiện có.

Thiết bị Conch cần các điểm cuối chuyển; Một máy chủ cũ hơn trả về lỗi bắt buộc cập nhật. Phản hồi tải lên hoặc cam kết bị mất được kiểm tra thông qua trạng thái chuyển và không bao giờ được phát lại một cách mù quáng. Nếu trạng thái không khả dụng, hãy kiểm tra điểm đến trước khi thử lại. Hủy bỏ loại bỏ giai đoạn chưa được công bố khi có thể truy cập được; Một ấn phẩm đã hoàn thành vẫn là một tập tin hoàn chỉnh. Conch hết hạn giai đoạn bị bỏ rơi sau 15 phút nhàn rỗi và làm sạch dàn dựng được ghi lại sau khi khởi động lại. Quy trình ứng dụng Cái chết có thể để lại các tệp tạm thời cục bộ; chuyển không tiếp tục trong quá trình khởi động lại.

## SSH { #ssh }

Định cấu hình máy chủ lưu trữ, cổng và tên người dùng, sau đó chọn Xác thực mật khẩu hoặc chọn **Khóa riêng tư** và **Nhập khóa riêng tư** để nhập tệp không lớn hơn 256 KIB. Đối với một khóa được mã hóa, hãy nhập cụm mật khẩu của nó. Sử dụng **Xác minh & ghim khóa máy chủ** để xem lại dấu vân tay của máy chủ, sau đó chọn **Lưu** để lưu trữ thiết bị và thông tin đăng nhập. Sau khi được ghim, các kết nối sau phải khớp với khóa máy chủ đó. Thông tin đăng nhập được lưu trữ mã hóa trên thiết bị. Cài đặt cấu trúc xuất loại trừ mật khẩu, khóa riêng và cụm mật khẩu khóa; Bản sao lưu `.agora` Chỉ bao gồm chúng với tùy chọn Bao gồm bí mật rõ ràng. Truyền tải SSH trực tiếp tách biệt với proxy HTTP được chia sẻ của Agora.

## Xác nhận { #confirmation }

Các lệnh có thể yêu cầu xác nhận hoặc luôn được phép cho mỗi máy chủ được định cấu hình. Coi cả hai loại shell là khả năng tin cậy cao: Quyền của tài khoản từ xa xác định những gì mô hình có thể thay đổi.

Xem [Gọi công cụ](tools.md), [Proxy mạng](proxy.md) và [Quyền riêng tư và bảo mật](privacy.md).
