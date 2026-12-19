# Tham số tạo nội dung { #generation }

Mở **Cài đặt → Tạo nội dung** để định cấu hình các tham số yêu cầu mặc định. Ghi đè cụ thể cho cuộc hội thoại có thể thay thế các giá trị này.

## Các thông số chung { #common-parameters }

- Nhiệt độ kiểm soát sự ngẫu nhiên.
- Top p giới hạn khối lượng xác suất tích lũy.
- Top k giới hạn mã thông báo ứng cử viên được hỗ trợ.
- Mã thông báo đầu ra tối đa giới hạn phản hồi được tạo.
- Các hình phạt về tần suất và sự hiện diện không khuyến khích lặp lại nếu được hỗ trợ.

Agora chỉ gửi các tham số được hỗ trợ bởi giao thức nhà cung cấp đã chọn.

## Suy luận { #thinking }

Bật ngân sách tư duy và chọn ngân sách mã thông báo hoặc mức lý luận được hỗ trợ: **Tối thiểu**, **Thấp**, **Trung bình**, **Cao**, **Rất cao**, hoặc **Tối đa**. nhà cung cấp và hỗ trợ mô hình khác nhau; Các điều khiển không được hỗ trợ có thể bị bỏ qua hoặc dịch bởi bộ điều hợp nhà cung cấp đó.

## Tầng dịch vụ tương thích OpenAI { #openai-compatible-service-tier }

Đối với các điểm cuối tương thích, tầng dịch vụ có thể là **Tắt**, **Tự động**, **Mặc định**, **Linh hoạt** hoặc **Nhanh**. Tính khả dụng, độ trễ và thanh toán được kiểm soát bởi nhà cung cấp.

## Chất lượng ảnh { #image-quality }

Chất lượng hình ảnh áp dụng cho hình ảnh mới Agora Chuẩn bị cho đầu vào mô hình, bao gồm các tệp đính kèm, hình ảnh công cụ, hình ảnh được tạo, ảnh chụp màn hình điện thoại, trang PDF và khung video. Chọn ánh sáng (1024 px/JPEG 75), Balanced (2048 px/JPEG 80, mặc định), Cao (4096 px/JPEG 95), hoặc tùy chỉnh. Custom hỗ trợ một cạnh dài nhất từ 128 đến 8192 px và JPEG chất lượng từ 1 đến 100. Cài đặt lưu ngay lập tức; Giá trị tùy chỉnh vẫn có sẵn khi chuyển đổi cài đặt trước. Hình ảnh với minh bạch sử dụng PNG. Hình ảnh raster hiện có không bao giờ được phóng to.

Thay đổi chất lượng ảnh hưởng đến quá trình xử lý tiếp theo. Các tệp đính kèm đã hoàn thành, lịch sử và các yêu cầu được xếp hàng hoặc thử lại giữ lại các byte hình ảnh hiện có của chúng. Các lô PDF và video giữ chất lượng được chọn khi bắt đầu xử lý. Hình ảnh phiên từ xa bảo tồn các byte nhận được ban đầu của chúng.

## Cài đặt liên quan { #related-settings }

Lập ngân sách theo ngữ cảnh và Compact được cấu hình riêng trong [Ngữ cảnh](context.md). Tiêu đề tự động sử dụng [Tạo tiêu đề](title-generation.md) và mặc định hình ảnh cụ thể sử dụng [Tạo ảnh](image-generation.md).
