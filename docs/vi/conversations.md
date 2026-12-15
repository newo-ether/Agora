# Cuộc trò chuyện { #conversations }

Agora lưu trữ các cuộc trò chuyện dưới dạng cây thông điệp. Chỉnh sửa tin nhắn trước đó hoặc tạo lại câu trả lời sẽ tạo một nhánh khác mà không xóa nhánh khác.

## Tạo và điều hướng { #create-and-navigate }

Sử dụng ngăn kéo hội thoại để tạo, đổi tên, tìm kiếm, ghim, lưu trữ hoặc xóa các cuộc hội thoại. Bên trong một cuộc trò chuyện, các điều khiển chi nhánh cho phép bạn di chuyển giữa các câu trả lời anh chị em nơi tồn tại các lựa chọn thay thế.

Cuộn để hiển thị các nút ở bên phải. Các mũi tên giữa nhảy giữa các thông điệp của riêng bạn. Mở **Nhiều → Điều hướng tin nhắn** để chuyển đến bất kỳ tin nhắn nào, bao gồm cả thư trả lời. Điểm đến sáng lên một thời gian ngắn.

Đối với một thông báo dài bất thường, **Đọc toàn bộ tin nhắn** mở cùng một bảng như nhấn lâu vào bong bóng và chọn **Chọn văn bản**. Sử dụng bản sao ở đó để sao chép toàn bộ tin nhắn.

## Gửi và tạo { #send-and-generate }

Thanh dưới cùng chọn mô hình và hiển thị tỷ lệ sử dụng bối cảnh ước tính. Trong một thế hệ bình thường — bao gồm cả Compact — điều khiển gửi theo cùng một trạng thái thế hệ: nó trở thành **Dừng** khi không có bản nháp hoặc tệp đính kèm nào đang chờ và vẫn **Gửi** khi nội dung có thể được xếp hàng. Nội dung được xếp hàng được gửi tự động sau khi kết thúc thế hệ hoạt động.

Các cuộc hội thoại dài sử dụng ngân sách và hành vi Compact được định cấu hình trong **Cài đặt → Ngữ cảnh**. Xem [Ngữ cảnh](context.md).

## Tiêu đề và lời nhắc { #titles-and-prompts }

Tiêu đề hội thoại có thể được tạo tự động bằng [Tạo tiêu đề](title-generation.md). Một cuộc hội thoại có thể kế thừa [Lời nhắc hệ thống](system-prompts.md) mặc định hoặc chọn một cuộc hội thoại khác.

## Tập tin đính kèm { #attachments }

Bạn có thể đính kèm hình ảnh, video, tệp PDF và tệp được hỗ trợ trong trường tin nhắn. Khả năng của nhà cung cấp và các mô hình phiên mã / tạo được kích hoạt xác định cách xử lý từng tệp đính kèm.

## Các cuộc gọi thoại { #voice-calls }

Sử dụng nút gọi thoại để trò chuyện qua lại. Trong quá trình phiên âm, bạn có thể tiếp tục nói. Nếu sự công nhận vẫn đang chờ xử lý, Agora tham gia tiếp tục vào cùng một lượt. Khi trợ lý đang đọc to, Agora kiểm tra xem có gián đoạn trước khi gửi một lượt khác. Tai nghe có thể làm giảm tiếng vang của loa.

## Phiên làm việc từ xa { #remote }

Kết nối với máy tính đang chạy [Filo](https://github.com/newo-ether/filo) Để mở phiên Codex hoặc Claude được hỗ trợ. **Trực tuyến** Cho thấy Agora có thể tiếp cận dịch vụ. Nếu một phiên chỉ cho phép truy cập lịch sử, bạn có thể đọc nó trong khi máy khách ban đầu vẫn giữ quyền kiểm soát.

- **Hỏi Người Dùng** Xuất hiện phía trên trường thông báo. Chọn một tùy chọn hoặc nhập một câu trả lời. **Gửi** Gửi câu trả lời và **Bỏ qua** Các câu hỏi chưa được trả lời. Nút đã chọn quay trong quá trình gửi. Một câu trả lời trong lịch sử là chỉ đọc.
- **Việc cần làm** Hiển thị kế hoạch có cấu trúc của lượt hiện tại. **Mục tiêu** Hiển thị mục tiêu thread. Nhấn vào một trong hai viên nang để xem chi tiết. Chỉ nhìn thấy mục tiêu là bình thường khi đại lý không cung cấp kế hoạch. Một danh sách kiểm tra ở dạng văn bản thuần túy vẫn nằm trong cuộc trò chuyện.
- Nếu tải lên được hỗ trợ, hãy chọn ảnh hoặc tệp hoặc dán hình ảnh vào trường tin nhắn. Xem lại bản xem trước trước khi gửi. Tệp gốc đi đến máy tính.
- Đối với thẻ hình ảnh được tạo Codex, hãy sử dụng Filo 0.5.1 trở lên và giữ hình ảnh đã lưu trên máy tính. Nhấn vào hình ảnh để phóng to nó. Chi tiết công cụ Claude PowerShell hiển thị lệnh dưới dạng mã với đầu ra của nó bên dưới.
