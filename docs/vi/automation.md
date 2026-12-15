# Tự động hóa { #automation }

Agora cung cấp đã lưu **Tác vụ** và phạm vi hội thoại **Vòng lặp**. Mở **Cài đặt → Tự động hóa** để kiểm soát truy cập mô hình và thực thi nền Android.

## Tác vụ { #tasks }

Mở **Tác vụ** Từ điều hướng ứng dụng để tạo và quản lý lời nhắc đã lưu. Một nhiệm vụ chứa tên và lời nhắc, ghi đè mô hình tùy chọn và lịch trình cron năm trường tùy chỉnh, một lần, hàng ngày, hàng tuần, hàng tháng, hàng năm hoặc tùy chỉnh.

Sử dụng **Chạy ngay** để thực hiện một nhiệm vụ mà không cần chờ đợi lịch trình của nó. Mỗi lần thực hiện tạo lịch sử với trạng thái và cuộc trò chuyện được tạo của nó. Tắt thực thi theo lịch trình sẽ giữ cho tác vụ có sẵn để chạy thủ công. Lịch trình một lần phải có trong tương lai.

## Vòng lặp hội thoại { #conversation-loops }

Một vòng lặp thuộc về một cuộc trò chuyện và bắt đầu một thế hệ khác sau một khoảng thời gian được định cấu hình. Nó có thể đưa ra lời nhắc trên mỗi chu kỳ và có giới hạn an toàn chu kỳ tối đa. Chỉ một vòng lặp hoạt động có thể thuộc về một cuộc trò chuyện.

## Công cụ { #tools }

**Truy cập tác vụ và vòng lặp** bị vô hiệu hóa theo mặc định. Khi được bật, mô hình có thể tạo, liệt kê và xóa các tác vụ và có thể bắt đầu hoặc dừng vòng lặp của cuộc hội thoại hiện tại. Quyền được kiểm tra lại khi một công cụ thực thi, vì vậy việc tắt nó sẽ chặn một cuộc gọi được đề xuất trước đó từ việc thay đổi trạng thái tự động hóa.

!!! warning "Cảnh báo"
    Chỉ bật quyền truy cập tự động khi bạn muốn mô hình thay đổi lịch trình liên tục. Lời nhắc theo lịch trình có thể gọi cho các nhà cung cấp và các công cụ được bật trong nền.

## Thực thi nền { #background-execution }

Agora thường sử dụng báo động không chính xác thân thiện với pin, vì vậy Android có thể làm chậm quá trình chạy.

**Thực thi chính xác** Yêu cầu báo động chính xác cho các nhiệm vụ và vòng lặp. Trên Android 12 trở lên, cho phép nó mở hệ thống **Báo thức & Nhắc nhở** Truy cập luồng khi cần thiết. Nếu quyền truy cập bị từ chối hoặc sau đó bị thu hồi, Agora sẽ tắt việc thực thi chính xác và quay trở lại việc lên lịch không chính xác.

**Tối ưu hóa pin** Báo cáo liệu Android hiện đang tối ưu hóa Agora. Nhấn vào hàng để mở cài đặt tối ưu hóa pin chung của Android. Agora làm mới trạng thái khi trang mở hoặc tiếp tục; nó không trực tiếp yêu cầu miễn trừ cho chính nó.

Báo động chính xác và miễn tối ưu hóa pin có thể cải thiện độ tin cậy của nền, nhưng chúng không ghi đè mạng, thiết bị-nhà cung cấp hoặc các hạn chế nền Android khác.

## Sự đáng tin cậy { #reliability }

Các nhiệm vụ và vòng lặp sử dụng đường dẫn tạo cuộc trò chuyện thông thường và không tạo người viết thứ hai khi cuộc trò chuyện bận. Chạy tự động hóa hiển thị một thông báo đang diễn ra. Nếu một cuộc trò chuyện mục tiêu đã tạo ra, tự động hóa báo cáo kết quả bận thay vì tạo ra một cuộc chạy cạnh tranh.
