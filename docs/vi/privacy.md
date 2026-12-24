# Quyền riêng tư và bảo mật { #privacy-security }

Agora là một khách hàng của BYOK. Nó không vận hành chuyển tiếp để hoàn thành trò chuyện: Yêu cầu chuyển từ thiết bị của bạn đến nhà cung cấp, máy chủ mô hình hoặc điểm cuối công cụ mà bạn định cấu hình.

## Dữ liệu được lưu trữ trên thiết bị { #data-stored-on-the-device }

Các cuộc hội thoại, cây tin nhắn, nhiệm vụ, vòng lặp, ký ức, lời nhắc, tệp đính kèm và phương tiện công cụ được lưu trữ trong cơ sở dữ liệu / tệp được quản lý bởi Agora. Cài đặt thông thường sử dụng tùy chọn Android. Cài đặt bí mật thường sử dụng phong bì AES-256-GCM được hỗ trợ bởi kho khóa Android; Bản rõ kế thừa vẫn có thể đọc được và lỗi mã hóa cố tình lưu trữ bản rõ hơn là mất giá trị.

Xóa dữ liệu ứng dụng hoặc gỡ cài đặt ứng dụng sẽ xóa dữ liệu do ứng dụng quản lý trừ khi sao lưu Android hoặc kho lưu trữ đã xuất lưu giữ dữ liệu đó.

## Khi dữ liệu rời khỏi thiết bị { #when-data-leaves-the-device }

Chỉ các tính năng bạn sử dụng tạo lưu lượng truy cập tương ứng của họ:

- Các yêu cầu trò chuyện, tiêu đề, phiên âm, hình ảnh và nhúng đi đến mô hình / nhà cung cấp đã chọn của họ
- Truy vấn web đi đến nhà cung cấp tìm kiếm đã chọn
- Các cuộc gọi MCP chuyển đến các máy chủ MCP đã bật
- Conch hoặc SSH Các hoạt động đi đến các thiết bị được định cấu hình
- Từ xa gửi yêu cầu, câu trả lời và tải lên đã chọn đến máy tính Filo đã định cấu hình và nhận lịch sử và hình ảnh được yêu cầu
- Tài khoản OpenAI và ChatGPT nhận ID cuộc trò chuyện dưới dạng khóa bộ nhớ cache nhắc. Điểm cuối OpenAI tùy chỉnh nhận được nó khi bộ đệm được bật
- Cập nhật kiểm tra truy xuất siêu dữ liệu phát hành khi khởi động ứng dụng, nhiều nhất một lần mỗi ngày
- Biểu mẫu xếp hạng tùy chọn chỉ gửi xếp hạng, tên, email và nhận xét mà bạn gửi cho `https://newoether.com/api/rating`
- Sau một sự cố, một báo cáo được lưu trữ cục bộ; Trong lần khởi chạy tiếp theo, bạn có thể gửi dấu vết ngăn xếp, phiên bản ứng dụng / Android, nhà sản xuất thiết bị / mô hình, dấu thời gian và thẻ chẩn đoán bị ràng buộc một cách rõ ràng tới `https://newoether.com/crash`

Báo cáo sự cố không bao giờ được tải lên tự động và không chứa văn bản hội thoại, thông tin đăng nhập hoặc số nhận dạng thiết bị. Agora không có đường dẫn phân tích / đo từ xa chung.

## Sao lưu và bí mật { #backups-and-secrets }

A `.agora` Xuất là một kho lưu trữ zip. Nếu bạn bao gồm các khóa / bí mật API một cách rõ ràng, các giá trị đó không được mã hóa bên trong kho lưu trữ. Giữ tệp đó ở chế độ riêng tư và xóa các bản sao bạn không cần nữa.

## Proxy và vận chuyển { #proxy-and-transport }

Proxy mạng được cấu hình bao gồm lưu lượng máy khách HTTP được chia sẻ, không phải SSH trực tiếp, suy luận trên thiết bị hoặc mạng quy trình môi trường cách ly. TLS và sự tin tưởng điểm cuối vẫn quan trọng. Conch Mã hóa lớp ứng dụng yêu cầu khóa API; Phím trống Conch Sử dụng JSON đơn giản và dựa vào HTTPS để bảo mật vận chuyển.

Xem lại URL điểm cuối, chứng chỉ máy chủ, điều khoản nhà cung cấp và quyền công cụ trước khi gửi nội dung nhạy cảm.
