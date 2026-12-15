# Tìm cuộc trò chuyện { #conversation-search }

Mở **Cài đặt → Tìm kiếm cuộc trò chuyện** để định cấu hình từ khóa và truy cập ngữ nghĩa vào các cuộc hội thoại trước đó.

## Truy cập { #access }

**Truy cập cuộc trò chuyện cũ** được bật theo mặc định. Tắt nó để ngăn công cụ tìm kiếm cuộc trò chuyện của mô hình truy xuất nội dung cuộc trò chuyện trước đó. Các quyền nhớ hoạt động và bộ nhớ lưu được định cấu hình riêng biệt.

## Bộ nhớ đệm { #caching }

**Tự động lưu bộ đệm các tin nhắn mới** được bật theo mặc định. Với mô hình nhúng hoạt động, Agora lập chỉ mục các thông báo có thể tìm kiếm mới được duy trì. Khi bạn chuyển đổi mô hình nhúng hoạt động, nó cũng sẽ lấp đầy các phần nhúng thông báo bị thiếu của mô hình đó trong khi bật bộ đệm tự động được bật.

Khi bộ nhớ đệm tự động tắt, các tin nhắn mới vẫn chưa được lưu vào bộ nhớ đệm cho đến khi bạn bắt đầu lưu vào bộ nhớ đệm theo cách thủ công. **Hiển thị thông báo tin nhắn chưa lưu bộ đệm** chỉ hiển thị ở trạng thái này và kiểm soát các lời nhắc có thể cung cấp hành động **Lưu bộ đệm ngay**.

## Phương pháp tìm kiếm { #search-methods }

Chọn **Từ khóa** hoặc **Ngữ nghĩa (RAG)** độc lập cho:

- **Phương thức tìm kiếm của mô hình**, được sử dụng bởi các cuộc gọi công cụ mô hình;
- **Phương thức tìm kiếm thủ công**, được sử dụng bởi thanh tìm kiếm trong ngăn kéo hội thoại.

Không thể chọn tìm kiếm ngữ nghĩa cho đến khi cấu hình ít nhất một mô hình nhúng. Tìm kiếm từ khóa không yêu cầu bộ đệm nhúng.

## Mô hình nhúng { #embedding-models }

Thêm điểm cuối nhúng từ xa hoặc nhập các mô hình nhúng GGUF cục bộ. Một mô hình đang hoạt động tại một thời điểm. Mỗi hàng hiển thị mô hình là cục bộ hay từ xa và có bao nhiêu thông báo có thể tìm kiếm được lưu vào bộ nhớ cache cho nó.

Đối với tìm kiếm văn bản cục bộ, **Mô hình đề xuất** cung cấp EmbeddingGemma 300M, EmbeddingGemma 2 và QWEN3 Embedding 0,6b. Tải xuống một mô hình trong hàng của nó, lưu bản nháp, sau đó chọn mô hình hoạt động.

Sử dụng **Bộ nhớ đệm** để lấp đầy các phần nhúng bị thiếu. Một bộ nhớ cache đã xếp hàng đợi không có tổng số hiển thị đáng tin cậy **Đang tải**. Khi công việc bắt đầu, hàng hiển thị số lượng còn lại của một thế hệ và xác định tiến độ cho đến khi số đếm cuối cùng và làm mới sổ cái hoàn tất. Một công nhân không thành công giữ số lượng còn lại đáng tin cậy cuối cùng và ưu đãi **Thử lại**. Hoàn thành thành công giải quyết trực tiếp đến **Lưu lại bộ đệm**, yêu cầu xác nhận trước khi xây dựng lại bộ đệm của mô hình đó. Thay đổi mô hình hoạt động cũng có thể điền các mục nhập bị thiếu khi bật bộ đệm tự động.

Để tạm dừng lập chỉ mục, hãy chọn **Dừng** từ menu ba chấm của mô hình hoặc phần bộ nhớ cache của nó. Điều này giữ các vectơ hiện có và tạm dừng hoạt động tự động cho mô hình đó trên thiết bị này. Các mô hình khác và tùy chọn bộ đệm tự động toàn cầu không thay đổi. Sử dụng **Bộ nhớ đệm** để tiếp tục hoặc **Lưu lại bộ đệm** để xây dựng lại.

Các mô hình nhúng từ xa nhận văn bản phải được nhúng. Siêu dữ liệu chỉ mục và bộ nhớ cache được lưu trữ cục bộ.

## Truy xuất nâng cao { #advanced-retrieval }

Cấu hình:

- một phạm vi ngữ cảnh từ 4–32 bước hội thoại;
- 5–30 kết quả trả về;
- ngưỡng tương tự từ 0–1 (mặc định là 0,5).

Xem [Mô hình nhúng và RAG](embedding.md), [Bộ nhớ và bộ nhớ đệm](memory.md) và [Quyền riêng tư và bảo mật](privacy.md).
