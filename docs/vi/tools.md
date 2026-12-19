# Gọi công cụ { #agentic-tools }

Agora có thể cho phép một công cụ gọi mô hình qua nhiều thế hệ.

## Khả năng có sẵn { #available-capabilities }

Tùy thuộc vào cài đặt, xây dựng và hỗ trợ nhà cung cấp, các công cụ bao gồm:

- Tìm kiếm trên web
- Tạo hình ảnh
- Bộ nhớ hoạt động và lưu trữ
- Tìm kiếm cuộc trò chuyện trong quá khứ
- Máy chủ MCP
- Nhiệm vụ và vòng lặp tự động hóa
- Điều khiển từ xa Conch/SSH, quản lý công việc lâu bền, hoạt động tập tin và `file_view_image`
- Môi trường cách ly F-Droid Alpine

## Sử dụng điện thoại { #phone-use }

Trong Cài đặt → Công cụ → Sử dụng điện thoại, **Số ảnh chụp màn hình tối đa** mặc định là 5. Thanh trượt cung cấp 1 đến 16 hình ảnh, với **Không giới hạn** ở bên phải 16. Giới hạn số chỉ gửi những hình ảnh gần đây nhất từ các công cụ điện thoại tích hợp sẵn; Không giới hạn loại bỏ giới hạn số lượng đó. Thay đổi áp dụng cho thế hệ mới. Không tùy chọn nào xóa ảnh chụp màn hình khỏi cuộc trò chuyện hoặc ảnh hưởng đến tệp đính kèm của người dùng, hình ảnh được tạo hoặc hình ảnh từ các công cụ khác.

## Hỏi người dùng { #ask-user }

Cài đặt tương tác kiểm soát xem mô hình có thể hỏi bạn một câu hỏi hay không. Các câu hỏi chặn chờ câu trả lời của bạn trong năm phút theo mặc định. Thanh trượt thời gian chờ có bảy cài đặt trước: 1, 2, 5, 10, 15, 30 và 60 phút và lưu khi bạn nhả nó. Một bộ câu hỏi chia sẻ một thời gian chờ. Khi nó hết hạn, các câu trả lời đã gửi sẽ được lưu giữ và các câu hỏi khác trả về không được trả lời. Các câu hỏi không chặn vẫn có sẵn trong khi mô hình tiếp tục hoạt động. Thay đổi áp dụng cho thế hệ mới.

## Quyền và mặc định { #permissions-and-defaults }

Tìm kiếm trên web, bộ nhớ hoạt động, bộ nhớ đã lưu, truy cập trò chuyện trong quá khứ và quyền Shell toàn cầu được bật theo mặc định. Các cuộc gọi shell vẫn yêu cầu một thiết bị được định cấu hình và chính sách xác nhận của nó vẫn có thẩm quyền. Các công cụ tự động hóa bị vô hiệu hóa theo mặc định. Tính khả dụng của MCP được kiểm soát trên mỗi máy chủ và cho mỗi công cụ.

Các cuộc gọi công cụ và kết quả trở thành một phần của giao thức hội thoại và có thể được gửi đến mô hình đã chọn trên các lần chuyển tiếp theo. Các công cụ bên ngoài nhận các đối số cần thiết cho cuộc gọi của chúng. Xem lại từng máy chủ và quyền trước khi kích hoạt nó.

thông tin đăng nhập tạo hình ảnh và nhúng đến từ các nhà cung cấp đã chọn của họ; Chúng không phải là bí mật công cụ phổ quát riêng biệt. Xem [MCP](mcp.md), [Tự động hóa](automation.md), [Shell từ xa (Conch)](shell.md) và [Quyền riêng tư và bảo mật](privacy.md).
