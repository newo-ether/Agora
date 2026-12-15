# Môi trường cách ly { #local-sandbox }

Môi trường PRoot tích hợp chạy các lệnh Linux trên thiết bị của bạn. Chọn Alpine, Debian hoặc Ubuntu; Mỗi bản phân phối giữ hệ thống Linux riêng và các gói được cài đặt.

## Sẵn có { #availability }

Phiên bản trên F-Droid hỗ trợ môi trường cách ly cục bộ. Các bản dựng của Google Play không cung cấp thực thi môi trường cách ly cục bộ.

## Chọn và cài đặt một bản phân phối { #choose-and-install-a-distribution }

Mở **Cài đặt → Terminal → Quản lý môi trường cách ly cục bộ**. Nếu hệ thống đã chọn chưa được cài đặt, hãy mở **Môi trường → Bản phân phối** và chọn Alpine, Debian hoặc Ubuntu. Việc lựa chọn áp dụng ngay lập tức và được ghi nhớ trên thiết bị này. Alpine là mặc định.

Chọn một bản phân phối không tải xuống. Nhấn vào hàng **Cài đặt** để tải xuống và cài đặt hệ thống Linux đã chọn. Nếu cài đặt không thành công, một thông báo tạm thời giải thích lý do tại sao; Sử dụng **Cài đặt** một lần nữa để thử lại. Khi hệ thống đã chọn đã sẵn sàng, các hàng thiết lập sẽ biến mất và bảng điều khiển hiển thị hệ thống đã cài đặt. Để chọn một phân phối khác từ một hệ thống đã cài đặt, trước tiên hãy đặt lại môi trường hiện tại; Đặt lại xóa hệ thống đó và các gói của nó.

## Gói và tệp { #packages-and-files }

Bảng điều khiển hiển thị bản phân phối và phiên bản đã chọn. Cài đặt, loại bỏ hoặc nâng cấp các gói thông qua các điều khiển hiện có. Đề xuất cài đặt nhanh Sử dụng tên gói của bản phân phối đó: Alpine sử dụng `apk` và `build-base`, trong khi Debian và Ubuntu sử dụng `apt` và `build-essential`. Các gói đã cài đặt vẫn với sự phân phối của chúng.

Tất cả các bản phân phối chia sẻ `/home/agora`, bao gồm các tệp đính kèm và các tệp làm việc của bạn. Chuyển đổi phân phối không sao chép hoặc xóa các tệp đó. Các chương trình được cài đặt bên trong một bản phân phối, bao gồm môi trường ảo và các tệp nhị phân được biên dịch, có thể phụ thuộc vào bản phân phối đó và có thể cần được cài đặt lại cho một bản phân phối khác.

Bảng điều khiển hiển thị mức sử dụng tệp riêng tư gần đúng cho hệ thống Linux đã chọn và thư mục nhà chung, bao gồm các tệp đính kèm. Bộ nhớ dùng chung bị loại trừ. Không có hạn ngạch môi trường cách ly 2 GB được thực thi; Dung lượng khả dụng phụ thuộc vào dung lượng còn lại của thiết bị.

**Duyệt tệp** Mở môi trường cách ly trong Trình quản lý tệp hệ thống. Tùy chọn **Bộ nhớ dùng chung** Access hiển thị các tệp được chia sẻ thiết bị tại `/mnt/shared`; Các lệnh sandbox có thể đọc và sửa đổi nội dung đó sau khi được cấp quyền truy cập.

## Đặt lại môi trường { #reset-an-environment }

**Đặt lại môi trường** Chỉ xóa hệ thống Linux của bản phân phối đã chọn và các gói đã cài đặt của nó. Các tệp nhà được chia sẻ và các bản phân phối khác vẫn còn nguyên vẹn. Hệ thống đã xóa không thể được khôi phục thông qua hoàn tác; Sử dụng **Cài đặt** Nếu bạn muốn có một hệ thống mới cho việc phân phối đó.

## Ranh giới an ninh { #security-boundary }

PRoot Chạy một vùng đất người dùng Linux; Nó không cung cấp một kernel riêng biệt hoặc một máy ảo phần cứng và không cấp Android root. Các lệnh chạy với quyền truy cập được cấp của ứng dụng. VPN, DNS riêng tư, cổng thông tin bị giam giữ hoặc chính sách nền Android có thể ảnh hưởng đến việc tải xuống và kết nối môi trường cách ly.

Xem [Gọi công cụ](tools.md) và [Quyền riêng tư và bảo mật](privacy.md).
