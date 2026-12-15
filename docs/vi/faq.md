# Câu hỏi thường gặp { #frequently-asked-questions }

## Yêu cầu trò chuyện có đi qua máy chủ trung gian của Agora không? { #does-agora-operate-a-chat-relay }

KHÔNG. Các cuộc hội thoại được lưu trữ cục bộ và các yêu cầu trò chuyện đi từ thiết bị đến nhà cung cấp hoặc điểm cuối mà bạn định cấu hình. Agora thực hiện các yêu cầu mạng tùy chọn / trực tiếp khác — ví dụ: kiểm tra cập nhật, xếp hạng hoặc báo cáo sự cố được gửi rõ ràng, tìm kiếm trên web, MCP, nhúng, dịch vụ hình ảnh và shell từ xa. Xem [Quyền riêng tư và bảo mật](privacy.md).

## Các khóa API được lưu trữ ở đâu? { #where-are-api-keys-stored }

Cài đặt bí mật thường sử dụng phong bì AES-256-GCM được hỗ trợ bởi kho khóa Android. Giá trị kế thừa được chấp nhận dưới dạng bản rõ, và lỗi mã hóa cố tình rơi vào bản rõ hơn là mất giá trị. Nếu bạn bao gồm các bí mật trong một bản sao lưu, chúng cũng không được mã hóa bên trong kho lưu trữ đó; Bảo vệ thiết bị và tập tin cho phù hợp.

## Những ngôn ngữ giao diện nào có sẵn? { #which-interface-languages-are-available }

Mặc định hệ thống cộng với tiếng Anh, tiếng Ả Rập, tiếng Đức, tiếng Tây Ban Nha, tiếng Pháp, tiếng Nhật, tiếng Hàn, tiếng Bồ Đào Nha Brazil, tiếng Nga, tiếng Việt, tiếng Trung giản thể và tiếng Trung truyền thống. Hướng dẫn sử dụng web có thể trở lại tiếng Anh khi không có bản dịch được duy trì.

## Tại sao một mô hình không xuất hiện? { #why-is-a-model-missing }

Mở **Cài đặt → Mô hình**, đồng bộ hóa nhà cung cấp và bật mô hình. Các mô hình tùy chỉnh cũng có thể được thêm vào thủ công. Thông tin đăng nhập của nhà cung cấp và URL cơ sở phải hợp lệ.

## Compact ảnh hưởng thế nào đến lịch sử trò chuyện? { #how-does-compact-affect-my-history }

Compact đánh dấu phần đã được tóm tắt mà vẫn giữ nguyên các tin nhắn gốc. Như khi tạo phản hồi thông thường, tin nhắn bạn gửi trong lúc tạo bản tóm tắt sẽ được đưa vào hàng đợi. Khi bạn xóa thẻ tóm tắt, mốc trước đó sẽ được khôi phục và nội dung cuộc trò chuyện vẫn được giữ nguyên. Xem [Ngữ cảnh](context.md).

## Conch có luôn sử dụng mã hóa đầu cuối không? { #is-conch-always-end-to-end-encrypted }

Chỉ khi thiết bị Conch có khóa API. Các yêu cầu Conch được xác thực sử dụng giao thức trao đổi khóa đã ký và giao thức yêu cầu được mã hóa của nó. Một máy chủ khóa trống chấp nhận JSON đơn giản ở lớp ứng dụng, chỉ dựa vào HTTPS nếu URL của nó sử dụng HTTPS. Xem [Shell từ xa (Conch)](shell.md).

## Có phải bản dựng nào cũng có môi trường cách ly Alpine không? { #are-local-models-available-in-every-build }

Tính khả dụng của môi trường cách ly Alpine phụ thuộc vào phiên bản của ứng dụng. Phiên bản được phân phối qua F-Droid bao gồm các tính năng môi trường cách ly trong sách hướng dẫn này. Phiên bản Google Play không bao gồm chúng.

## Làm cách nào để sao lưu dữ liệu? { #how-do-i-back-up-data }

Sử dụng **Cài đặt → Nhập và xuất**. Tệp `.agora` là một kho lưu trữ zip, với các danh mục có thể chọn và bí mật tùy chọn. Xem [Nhập và xuất](import-export.md).
