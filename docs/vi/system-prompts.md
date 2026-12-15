# Lời nhắc hệ thống { #system-prompts }

Mở **Cài đặt → Gợi ý hệ thống** để quản lý các cấu hình nhắc có thể sử dụng lại.

## Tạo và chỉnh sửa { #create-and-edit }

Lời nhắc mới bắt đầu từ **Trống** hoặc **Mặc định**. Biên tập viên có ba mẫu được đặt hàng:

- **Hệ thống** Xác định thông báo hệ thống hiển thị hoàn chỉnh của nhà cung cấp.
- **Người dùng** Xác định thông điệp người dùng thông thường.
- **Trợ lý** Xác định thông điệp trợ lý thông thường.

Sử dụng **Thêm biến** để chèn nhãn tròn vào con trỏ. **Văn bản thuần** Hiển thị cùng một mẫu với mắc cài đôi. **Tin nhắn của người dùng** Và **Phản hồi của trợ lý** Đánh dấu văn bản gốc đi đâu. Mỗi trong số hai mẫu này cần chính xác một `{{prompt}}` để lưu.

Sao chép hoặc cắt nhãn sẽ đặt nguồn của nó, chẳng hạn như `{{date}}`, trên khay nhớ tạm. Khi bạn dán, trình soạn thảo phong phú biến các biến được công nhận thành nhãn. Văn bản thuần túy giữ cho các niềng răng có thể nhìn thấy được. Để hiển thị tên biến theo nghĩa đen, hãy dán `\{{date}}`.

`{{memory_catalog}}` Liệt kê tên và mô tả bộ nhớ khi truy cập bộ nhớ đã lưu và các công cụ bộ nhớ được bật.

Các biến ngữ cảnh bao gồm `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}`, và `{{message_model_id}}`. `{{current_model_id}}` Là mô hình được chọn cho yêu cầu gửi đi. `{{message_model_id}}` được giải quyết riêng biệt cho từng thông điệp lịch sử thông thường từ mô hình đã tạo ra nó và trống khi thông điệp đó không có bản sắc mô hình. `{{model_id}}` kế thừa vẫn có thể đọc được dưới dạng bí danh của `{{current_model_id}}` nhưng không còn được cung cấp cho các mẫu mới.

Các biến hướng dẫn công cụ đã lưu cũ hơn không còn được cung cấp nữa. Nếu một mẫu tùy chỉnh vẫn chứa một mẫu, nó sẽ xuất hiện dưới dạng một mục không xác định có thể tháo rời và không đóng góp văn bản nào cho các bản xem trước hoặc yêu cầu. Mở trình soạn thảo không viết lại mẫu đã lưu.

Các biến giải quyết ngay lập tức trước mỗi yêu cầu của nhà cung cấp đi, bao gồm yêu cầu ban đầu, tiếp tục công cụ và thử lại vận chuyển. `{{active_memory}}` và `{{skill_catalog}}` được ghi lại một lần khi bắt đầu trả lời và vẫn cố định cho mọi yêu cầu của câu trả lời đó để duy trì sự ổn định của bộ nhớ cache. Các chỉnh sửa giữa trả lời áp dụng cho câu trả lời tiếp theo; Bộ nhớ hoạt động hiện tại có thể được đọc với `active_memory_read`. Bản xem trước của trình chỉnh sửa sử dụng các giá trị ví dụ mà không đóng băng các giá trị yêu cầu trong tương lai.

Mẫu hệ thống có cấu trúc đã chọn hoàn toàn sở hữu lời nhắc hệ thống thông thường. Agora không thêm bộ nhớ ẩn, kỹ năng, thời gian chạy hoặc văn bản hướng dẫn công cụ. Mẫu mặc định bắt đầu với một mục văn bản có thể chỉnh sửa có chứa phản hồi, công cụ, bộ nhớ, kỹ năng, cuộc trò chuyện trước đây, web, thiết bị, subagents và tự động hóa, đồng thời hỏi người dùng. Các phần này vẫn hiện diện bất kể các công cụ đã bật. Danh mục bộ nhớ và danh mục kỹ năng theo sau, với bộ nhớ hoạt động cuối cùng. Truy cập Cài đặt Kiểm soát Công cụ Tính khả dụng; Xóa một biến sẽ loại bỏ nội dung của nó khỏi lời nhắc.

Mẫu người dùng và trợ lý chỉ áp dụng cho các tin nhắn hội thoại thông thường. Thông điệp công cụ, đầm ngữ cảnh, tạo tiêu đề và các đường dẫn thế hệ đặc biệt khác giữ các định dạng chuyên dụng của chúng. Tiết kiệm là rõ ràng. Để lại một biên tập viên đã thay đổi hỏi có nên loại bỏ bản nháp của nó hay không.

## Quản lý và chọn { #manage-and-select }

Lời nhắc có thể được chỉnh sửa, sao chép, xóa và đánh dấu là mặc định chung. Một cuộc hội thoại có thể kế thừa mặc định đó hoặc chọn một lời nhắc đã lưu khác.

Chỉ các bản sao chính xác, chưa sửa đổi của các bản nâng cấp mặc định cũ hơn đã biết tự động nâng cấp tự động. Văn bản hệ thống tùy chỉnh và trình bao bọc thông báo được giữ nguyên. Mặc định tích hợp được xác định bởi ứng dụng và có thể thay đổi theo hành vi của sản phẩm.
