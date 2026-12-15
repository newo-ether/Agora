# Mô hình { #models }

Mở **Cài đặt → Mô hình** để chọn mô hình mặc định và chỉ định những mô hình đã cấu hình mà Agora có thể sử dụng.

## Mô hình mặc định { #default-model }

Chọn mặc định chung được sử dụng khi cuộc hội thoại không có ghi đè mô hình. Chỉ các mô hình đã bật mới xuất hiện trong bộ chọn này và trong bộ chọn mô hình trò chuyện.

## Mô hình tùy chỉnh { #custom-models }

Nếu nhà cung cấp không trả lại ID bạn cần, hãy thêm mô hình theo cách thủ công. Mỗi mục lưu trữ một nhà cung cấp, ID mô hình thô của nhà cung cấp và bí danh hiển thị tùy chọn. Biên tập viên giữ nhà cung cấp và ID thô riêng biệt; Trong trường hợp không có bí danh rõ ràng nào được lưu trữ, Agora có thể hiển thị bí danh thân thiện được suy luận.

Các mô hình tùy chỉnh được nhóm theo nhà cung cấp. Bật hoặc tắt chúng bằng hộp kiểm của họ hoặc mở một mục để chỉnh sửa hoặc xóa nó.

## Mô hình đã truy xuất { #fetched-models }

**Đồng bộ từ tất cả nhà cung cấp** Truy xuất danh mục mô hình từ các nhà cung cấp đã định cấu hình. Các nhà cung cấp chưa được cấu hình bị bỏ qua và hỗ trợ đồng bộ hóa phụ thuộc vào nhà cung cấp.

Khi trang mở ra, Agora chỉ bắt đầu đồng bộ hóa nếu dấu vân tay cấu hình nhà cung cấp hiện tại khác với lần đồng bộ hóa đầy đủ đã cố gắng cuối cùng. một bản ghi cố gắng đã hoàn thành ghi lại dấu vân tay ngay cả khi một hoặc nhiều nhà cung cấp không thành công; Việc hủy bỏ không ghi lại nó. Sử dụng hàng đồng bộ hóa để thử lại theo cách thủ công mà không thay đổi cấu hình nhà cung cấp.

Trong quá trình đồng bộ hóa, hàng vượt qua 250 ms đến **Đang đồng bộ...** với chỉ báo vòng tròn 24 dp. Agora không hiển thị một snackbar bắt đầu; nó báo cáo kết quả đã hoàn thành sau đó.

Các mô hình được tìm nạp được nhóm theo nhà cung cấp và có thể được tìm kiếm theo nhà cung cấp, ID mô hình thô, bí danh được lưu trữ hoặc bí danh suy luận. Hàng trình bày tên thân thiện riêng biệt với danh tính nhà cung cấp / API của nó. Sử dụng hộp kiểm để làm cho một mô hình có sẵn và mở hành động bí danh của nó để đổi tên nhãn hiển thị.

Vô hiệu hóa bất kỳ mô hình nào sẽ loại bỏ nó khỏi lựa chọn. Việc xóa một mô hình được thêm vào thủ công sẽ loại bỏ mục nhập cấu hình cục bộ đó; Không hành động nào xóa dữ liệu nhà cung cấp từ xa. Các tệp GGUF trò chuyện đã nhập được quản lý theo nhà cung cấp cục bộ trong [Nhà cung cấp API](provider.md).

## Tên nhà cung cấp trong nhãn mô hình { #provider-name-in-model-labels }

Hộp thoại Đổi tên và Trình chỉnh sửa mô hình tùy chỉnh bao gồm **Hiện tên nhà cung cấp** bên dưới trường Bí danh. Khi được bật, nhãn mô hình hoàn chỉnh hiển thị `Model name (Provider)`; Khi bị vô hiệu hóa, chúng chỉ hiển thị tên mô hình. Thay đổi hoặc xóa bí danh không thay đổi công tắc này. Danh sách cài đặt được nhóm nhà cung cấp giữ các nhãn nhà cung cấp riêng biệt của họ.

Nhấp vào **Lưu** để lưu cả bí danh và công tắc. Hủy, quay lại hoặc loại bỏ hộp thoại sẽ loại bỏ cả hai chỉnh sửa. Mô hình mới hiển thị nhà cung cấp theo mặc định. Khi nâng cấp, Agora khởi tạo công tắc một lần để bảo tồn bản trình bày trước đó của từng mô hình hiện có. Sự lựa chọn được bao gồm trong các bản sao lưu cài đặt.

Xem [Nhà cung cấp API](provider.md) và [Tham số tạo nội dung](generation.md).
