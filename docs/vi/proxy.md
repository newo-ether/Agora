# Proxy mạng { #network-proxy }

Mở **Cài đặt → Proxy mạng** Để định tuyến lưu lượng HTTP-Client được chia sẻ của Agora thông qua một proxy được định cấu hình.

## Phạm vi { #scope }

Proxy có thể ảnh hưởng đến các yêu cầu của nhà cung cấp, đồng bộ hóa mô hình, tìm kiếm trên web, MCP qua HTTP, cập nhật kiểm tra và báo cáo xếp hạng / sự cố được gửi rõ ràng khi các đường dẫn đó sử dụng máy khách được chia sẻ. Nó không minh bạch proxy:

- Kết nối SSH trực tiếp
- Suy luận llama.cpp địa phương
- Quy trình và mạng bên trong môi trường cách ly Alpine

Điểm đến vẫn có thể thấy siêu dữ liệu lưu lượng và nhà điều hành proxy có thể quan sát lưu lượng theo mã hóa của phương tiện giao thông.

## Xác thực và bỏ qua { #authentication-and-bypass }

Định cấu hình loại proxy, máy chủ, cổng, tên người dùng / mật khẩu tùy chọn và các quy tắc bỏ qua được giao diện người dùng chấp nhận. Kiểm tra tuyến đường trước khi dựa vào nó. Mật khẩu proxy chỉ được bao gồm trong xuất Agora nếu danh mục bí mật / api-key được chọn rõ ràng.

Xem [Quyền riêng tư và bảo mật](privacy.md).
