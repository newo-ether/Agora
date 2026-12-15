# Mô hình cục bộ { #local-models }

Agora có thể nhập các mô hình ngôn ngữ GGUF cho suy luận trên thiết bị llama.cpp.

## Nhập khẩu { #import }

Mở **Cài đặt → Nhà cung cấp → Cục bộ** và nhập tệp GGUF. Agora sao chép mô hình vào bộ nhớ do ứng dụng quản lý; Một tệp chiếu đa phương thức tùy chọn có thể được liên kết khi được hỗ trợ. Các mô hình đã nhập được bật tự động và có thể được chọn từ **Cài đặt → Mô hình** hoặc bộ chọn mô hình trò chuyện.

Chọn **Mô hình đề xuất** Trong trình chỉnh sửa mô hình cục bộ hoặc trong khi thiết lập. Nhấn vào biểu tượng tải xuống để bắt đầu. Nhấn vào vòng để tạm dừng, sau đó tiếp tục bằng biểu tượng phát hoặc xóa một phần tải xuống với ×.

Chọn từ Qwen3.5 (0,8b, 2b, 4b), Gemma 4 (E2B, E4B) và MiniCPM5 (1B, 2B). Trên các thiết bị có bộ nhớ hạn chế, hãy thử QWEN3.5 0.8b hoặc MiniCPM5 1B trước. Đối với Qwen3.5 và Gemma 4, hãy chọn **mmproj** trước khi tải xuống để bao gồm máy chiếu thị giác phù hợp cho đầu vào hình ảnh. Kích thước và tiến độ sau đó bao gồm cả hai tệp. Chỉ để nó bỏ chọn cho văn bản.

## Cấu hình và sử dụng { #configure-and-use }

Bối cảnh và khả năng tạo mô hình cụ thể phụ thuộc vào GGUF và bộ nhớ thiết bị có sẵn. Kích thước và mô hình ngữ cảnh lớn yêu cầu nhiều RAM hơn và có thể bị chậm hoặc không thành công trên các thiết bị bị ràng buộc.

## Xóa bỏ { #delete }

Xóa một mô hình cục bộ đã nhập sẽ loại bỏ GGUF được quản lý của Agora và tệp chiếu liên quan. Nó không xóa một tệp nguồn không liên quan bên ngoài bộ nhớ được quản lý của Agora.

Xem lại [Mô hình](models.md), [Tham số tạo nội dung](generation.md), và [Quyền riêng tư và bảo mật](privacy.md). Chỉ có phiên bản F-Droid bao gồm môi trường cách ly Alpine riêng biệt. Bạn không cần nó để chạy các mô hình với llama.cpp.
