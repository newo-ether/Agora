# Ngữ cảnh { #context }

Cài đặt ngữ cảnh kiểm soát mức độ lịch sử hội thoại có sẵn cho mỗi thế hệ và Agora thực hiện khi lịch sử đó tiếp cận ngân sách mã thông báo đã định cấu hình.

## Cửa sổ ngữ cảnh { #context-window }

Giới hạn chung được tính bằng token. Các mức đặt sẵn từ **4K** đến **1M**, với giá trị ban đầu là **256K**.

Ngân sách bao gồm yêu cầu hiển thị của nhà cung cấp: hướng dẫn hệ thống, định nghĩa công cụ được bật, văn bản đính kèm hoặc phiên âm hình ảnh được lưu trữ và nhánh hội thoại đã chọn. Agora ước tính những chi phí đó tại địa phương, sau đó giữ các thông điệp hoàn chỉnh mới nhất phù hợp. Một vòng gọi công cụ hoàn chỉnh không bao giờ được tách ra.

Chỉ báo ngữ cảnh trong thanh dưới cùng hiển thị mức sử dụng ước tính. Ước tính có thể khác với kế toán mã thông báo cuối cùng của nhà cung cấp vì các định dạng mã thông báo và định dạng phía nhà cung cấp khác nhau.

Kích thước cửa sổ trong cài đặt nâng cao của cuộc trò chuyện được ưu tiên. Nếu chưa đặt, Agora dùng giá trị đã lưu khi chỉnh sửa mô hình. Xóa nội dung ô này để khôi phục tính năng tự nhận diện. Nếu không nhận diện được mô hình từ xa, Agora dùng giá trị chung hiện tại. Mô hình cục bộ dùng kích thước ngữ cảnh riêng đã cấu hình.

## Trực quan hóa việc triển khai ngữ cảnh { #visualize-context-roll-out }

Bật **Trực quan hóa ngữ cảnh bị loại bỏ** để làm mờ các thông báo nằm ngoài cửa sổ hiện tại của nhà cung cấp có thể nhìn thấy. Các thông báo vẫn còn trong cuộc trò chuyện và có thể hiển thị lại với mô hình sau khi chuyển chi nhánh hoặc tăng ngân sách.

## Bối cảnh Compact { #context-compact }

Bối cảnh Compact Tóm tắt ngữ cảnh cũ hơn thành viên nang Compact bền trong khi giữ nguyên văn các tin nhắn gần đây. tin nhắn gốc không bị xóa.

- **Tự động thu gọn** bắt đầu khi mức sử dụng ước tính đạt ngưỡng đã đặt (mặc định 90%).
- Ở mục **Mô hình thu gọn**, chọn một mô hình đang bật để tạo bản tóm tắt. Khi bật giữ nguyên ngữ cảnh, Agora dùng mô hình của cuộc trò chuyện.
- **Tin nhắn gần đây cần giữ lại** Lưu giữ nguyên văn 0–20 tin nhắn gần đây sau ranh giới Compact.
- **Lời nhắc thu gọn** Kiểm soát các hướng dẫn tóm tắt.

Bạn cũng có thể mở chỉ báo ngữ cảnh trong thanh dưới cùng và chọn **Thu gọn ngữ cảnh**. Khi bạn chạy Compact theo cách thủ công, bạn có thể sử dụng các điều khiển phản hồi bình thường. Nút Dừng xuất hiện nếu trường thông báo trống. Bạn có thể xếp hàng đợi văn bản và tệp đính kèm để gửi sau khi kết thúc nhỏ gọn.

## Thẻ Compact { #compact-capsules }

Nhấn vào một viên nang Compact để đọc tóm tắt của nó. Menu tràn có thể thu hồi hoặc xóa viên nang.

Việc xóa một viên nang Compact chỉ loại bỏ ranh giới tóm tắt đó và kết nối lại nhánh xung quanh. Nó không xóa các tin nhắn hội thoại ban đầu.

!!! tip "Mẹo"
    Sử dụng ngân sách nhỏ hơn để giảm kích thước yêu cầu, hoặc sử dụng Compact khi một cuộc trò chuyện dài cần giữ nguyên trạng thái quan trọng trước đó mà không cần gửi nguyên văn từng tin nhắn cũ.

!!! note "Lưu ý"
    Compact là một bản tóm tắt được tạo ra. Xem xét các thông tin quan trọng trong viên nang trước khi dựa vào nó để làm việc lâu dài.
