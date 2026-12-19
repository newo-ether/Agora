# MCP { #model-context-protocol-mcp }

Agora có thể kết nối với các máy chủ MCP từ xa và hiển thị các công cụ của họ với các mô hình trò chuyện được hỗ trợ.

## Thêm một máy chủ { #add-a-server }

1. Mở **Cài đặt → MCP**.
2. Nhấn **Thêm máy chủ MCP**.
3. Chọn **Streamable HTTP** hoặc **SSE**.
4. Nhập tên hiển thị và URL máy chủ http:// hoặc https://.
5. Chỉ thêm các tiêu đề HTTP tùy chỉnh theo yêu cầu của máy chủ, sau đó lưu.

Streamable HTTP là phương tiện truyền tải hiện tại. SSE có sẵn cho các máy chủ MCP cũ.

Các giá trị tiêu đề tùy chỉnh sử dụng cùng một bộ nhớ cài đặt bí mật như các khóa API: Thông thường, một phong bì AES-GCM của kho khóa Android, với sự dự phòng văn bản gốc / lỗi mã hóa-thất bại. Chúng có thể chứa mã thông báo ủy quyền, vì vậy hãy bảo vệ thiết bị và xuất và không thêm tiêu đề mà máy chủ không yêu cầu.

## Kết nối và khám phá công cụ { #connection-and-tool-discovery }

Một máy chủ được kích hoạt kết nối trong nền. Trạng thái của nó được hiển thị là **Chờ**, **Đang kết nối**, **Đã kết nối** hoặc **Lỗi kết nối**. Sử dụng **Kết nối lại** từ menu máy chủ hoặc trình soạn thảo để thử lại Discovery.

Sau khi kết nối thành công, Agora liệt kê các công cụ của máy chủ. Mỗi công cụ được phát hiện được bật theo mặc định; Mở trình soạn thảo máy chủ để vô hiệu hóa các công cụ riêng lẻ. Vô hiệu hóa máy chủ làm cho tất cả các công cụ của nó không khả dụng mà không xóa cấu hình.

Các mô hình nhận được ba mục MCP cố định. `mcp_list_servers` Danh sách các máy chủ được kích hoạt có ID ổn định, trạng thái kết nối cục bộ và số lượng công cụ có sẵn, bao gồm các máy chủ và máy chủ không khả dụng không có công cụ. Nó không kết nối hoặc làm mới và bỏ qua URL điểm cuối, tiêu đề và chi tiết lỗi. `mcp_search_tools` Khám phá các công cụ có sẵn và trả về các lược đồ đầu vào đầy đủ của chúng; `mcp_call_tool` Gọi một phát hiện chính xác `tool_id` với một đối tượng `arguments`. Máy chủ xác thực các đối số cụ thể của công cụ.

Tìm kiếm là toàn cầu theo mặc định; Liệt kê đầu tiên là tùy chọn. Tìm kiếm hỗ trợ từ khóa, duyệt truy vấn trống, lọc và phân trang `server_id` chính xác. ID máy chủ không xác định hoặc bị vô hiệu hóa trả về `invalid_server`; Máy chủ đã bật hiện không được kết nối trả về `server_unavailable`. Một máy chủ được kết nối hợp lệ không có công cụ phù hợp trả về một trang trống. Một tìm kiếm có phạm vi không bao giờ âm thầm quay trở lại tìm kiếm toàn cầu. Chỉ có thể phát hiện hoặc gọi các công cụ được kết nối, bật.

Đọc thư mục, tìm kiếm và cuộc gọi sử dụng đường ống công cụ bình thường của Agora và kết quả của chúng vẫn còn trong lịch sử hội thoại. Thay đổi máy chủ hoặc danh sách công cụ của chúng không viết lại ba định nghĩa mục nhập hoặc kết quả trước đó, bảo toàn tính đủ điều kiện sử dụng lại bộ nhớ cache của bộ nhớ cache. Thêm mục nhập danh sách thay đổi tiền tố đó một lần; Lượt truy cập thực tế vẫn phụ thuộc vào nhà cung cấp, mô hình, lời nhắc hệ thống, cửa sổ ngữ cảnh và thời gian tồn tại của bộ nhớ cache.

## Chỉnh sửa hoặc xóa máy chủ { #edit-or-remove-a-server }

Nhấn vào máy chủ để chỉnh sửa giao thông, tên, URL, tiêu đề tùy chỉnh, trạng thái kết nối và các công cụ được bật. Sử dụng menu tràn của máy chủ để kết nối lại hoặc xóa nó.

Xóa máy chủ sẽ xóa cấu hình của nó và làm cho các công cụ của nó không khả dụng. Lịch sử cuộc trò chuyện hiện có được giữ lại.

## Sự bảo toàn { #security }

Một máy chủ MCP có thể gây ra các tác dụng phụ bên ngoài thông qua các công cụ của nó. Chỉ kết nối các máy chủ mà bạn tin tưởng, xem xét danh sách công cụ của họ và cấp thông tin xác thực hẹp nhất có thể. Ưu tiên HTTPS bên ngoài mạng cục bộ đáng tin cậy.

## Xử lý sự cố { #troubleshooting }

### Lỗi kết nối { #connection-error }

- Xác nhận URL có thể truy cập từ thiết bị Android.
- Xác minh rằng phương tiện vận chuyển đã chọn phù hợp với máy chủ.
- Kiểm tra tiêu đề xác thực và nhật ký máy chủ.
- Sử dụng **Kết nối lại** Sau khi thay đổi máy chủ.

### Không có công cụ nào xuất hiện { #no-tools-appear }

- Xác nhận máy chủ được bật và báo cáo **Đã kết nối**.
- Kết nối lại để làm mới Khám phá.
- Mở trình chỉnh sửa và đảm bảo các công cụ riêng lẻ được bật.

### Một công cụ không được cung cấp cho mô hình { #a-tool-is-not-offered-to-the-model }

Mô hình / nhà cung cấp đang hoạt động phải hỗ trợ gọi công cụ. Đồng thời xác minh rằng máy chủ và công cụ cụ thể đều được kích hoạt.
