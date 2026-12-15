# Bắt đầu { #getting-started }

Agora yêu cầu Android 8.0 trở lên. Chọn một nhà cung cấp được lưu trữ hoặc một mô hình cục bộ trong khi thiết lập.

## Cài đặt { #install }

Cài đặt Agora từ F-Droid, Google Play hoặc trang phát hành trên GitHub. Các tính năng tùy thuộc vào bản phân phối. Phiên bản trên F-Droid tích hợp môi trường cách ly Alpine.

## Thiết lập ban đầu { #first-setup }

1. Mở ngăn kéo hội thoại và chọn **Cài đặt**.
2. Mở **Nhà cung cấp**. Đăng nhập bằng **Tài khoản ChatGPT** hoặc **Tài khoản DeepSeek**, nhập thông tin đăng nhập cho nhà cung cấp API hoặc định cấu hình mô hình cục bộ. Xem [Mô hình cục bộ](local-model.md). Đăng nhập tài khoản cũng có sẵn trên màn hình chào mừng.
3. Mở **Mô hình**, đồng bộ hóa mô hình nhà cung cấp và bật các mô hình bạn muốn sử dụng.
4. Quay lại cuộc trò chuyện và chọn một mô hình ở thanh dưới cùng.
5. Gửi tin nhắn.

yêu cầu đi trực tiếp đến điểm cuối được định cấu hình cho nhà cung cấp đã chọn. Xem lại [Nhà cung cấp API](provider.md), [Mô hình](models.md), và [Quyền riêng tư và bảo mật](privacy.md).

## Xây dựng từ nguồn { #build-from-source }

Dự án hiện tại nhắm mục tiêu đến Android SDK 36 và sử dụng quy trình xây dựng kho lưu trữ với JDK 21. Android Studio và các thành phần SDK / NDK Android bắt buộc phải được cài đặt. Làm theo các hướng dẫn kho lưu trữ và sử dụng các tập lệnh xây dựng gốc thay vì giả sử đường cơ sở SDK / JDK cũ hơn.

## Thiết lập tùy chọn { #optional-setup }

- Định cấu hình ngữ cảnh và Compact dưới [Ngữ cảnh](context.md).
- Bật các công cụ bên ngoài trong [Gọi công cụ](tools.md).
- Nhập mô hình GGUF dưới [Mô hình cục bộ](local-model.md).
- Định cấu hình ngôn ngữ và ngoại hình dưới [Giao diện](appearance.md) và [Ngôn ngữ](language.md).
