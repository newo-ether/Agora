# Nhà cung cấp API { #api-providers }

Mở **Cài đặt → Nhà cung cấp**, sau đó chọn nhà cung cấp để chỉnh sửa điểm cuối, giao thức, thông tin đăng nhập hoặc mô hình cục bộ.

## Các nhà cung cấp tích hợp { #built-in-providers }

Agora bao gồm các cấu hình cho OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope / Qwen, OpenRouter, OpenCode GO, GROQ, Ollama và các mô hình địa phương. Danh mục nhà cung cấp và hành vi điểm cuối có thể thay đổi độc lập với ứng dụng.

Đối với nhà cung cấp từ xa, trường URL cơ sở hiển thị mặc định tích hợp hiệu quả của nó khi không có ghi đè nào được lưu trữ. Thay vào đó, các nhà cung cấp không có điểm cuối tích hợp có thể hiển thị trình giữ chỗ. Ghi đè trống sẽ giải quyết trở lại mặc định của nhà cung cấp nơi tồn tại. Chỉnh sửa URL cơ sở lưu tự động sau khi tạm dừng 500 ms; Không có hành động lưu riêng biệt.

### Đăng nhập tài khoản { #account-sign-in }

Chọn **Tài khoản ChatGPT** hoặc **Tài khoản DeepSeek** để đăng nhập bằng dịch vụ tương ứng. Tài khoản ChatGPT luôn sử dụng API phản hồi. Các mô hình có sẵn, mức độ tư duy và cấp dịch vụ phụ thuộc vào nhà cung cấp và mô hình. **Nhanh** Thay đổi cấp dịch vụ riêng biệt với nỗ lực tư duy.

## Nhà cung cấp tùy chỉnh { #custom-providers }

Điểm cuối tùy chỉnh có thể sử dụng giao thức tương thích với OpenAI, Google hoặc Anthropic. Định cấu hình URL cơ sở và giao thức của nó để phù hợp với máy chủ. Đồng bộ hóa mô hình tuân theo giao thức đã chọn và các mô hình vẫn có thể được thêm theo cách thủ công khi không có phát hiện.

**Responses API** Chuyển từ hoàn thành trò chuyện sang điểm cuối `/responses` của nhà cung cấp. Nó có sẵn cho nhà cung cấp OpenAI tích hợp và các nhà cung cấp tùy chỉnh sử dụng giao thức tương thích OpenAI.

## Khóa API { #api-keys }

Một nhà cung cấp có thể lưu trữ nhiều khóa API có tên. Chọn nút radio bên cạnh một phím để làm cho nó hoạt động cho nhà cung cấp đó. Các phím có thể được thêm, chỉnh sửa hoặc xóa độc lập.

Các khóa API được lưu trữ trong Preferences thay vì cơ sở dữ liệu hội thoại phòng. `SecretCrypto` Thường áp dụng phong bì Android Keystore AES-256-GCM, nhưng bản rõ kế thừa vẫn có thể đọc được và lỗi mã hóa trở lại văn bản rõ ràng hơn là mất giá trị. Yêu cầu chỉ gửi thông tin đăng nhập đang hoạt động đến đích đã định cấu hình khi cần. Vì URL cơ sở xác định máy chủ được liên hệ, hãy xác minh các điểm cuối tùy chỉnh một cách cẩn thận.

## OpenAI nhắc bộ nhớ đệm { #openai-prompt-caching }

Tài khoản OpenAI và ChatGPT Gửi ID hội thoại tương tự như `prompt_cache_key` qua các lượt thông thường và các cuộc gọi công cụ. Trên một điểm cuối tương thích OpenAI tùy chỉnh, hãy sử dụng **Nâng cao → Bộ nhớ đệm** để kiểm soát khóa này. Tắt nó sẽ bỏ qua khóa và giữ định dạng thông báo hệ thống thông thường của điểm cuối.

Đối với GPT-6.2 trở lên, Agora đặt hướng dẫn có thể sử dụng lại ngay từ đầu dưới dạng thông báo dành cho nhà phát triển. OpenAI và các điểm cuối tùy chỉnh hỗ trợ bộ nhớ cache sử dụng bố cục này trên cả hai API. Dịch vụ quyết định số lượng mã thông báo có thể sử dụng lại. Các thay đổi đối với mô hình, công cụ hoặc hướng dẫn sớm có thể làm giảm số lần đọc bộ nhớ cache. Xem [OpenAI nhắc bộ nhớ đệm](https://developers.openai.com/api/docs/guides/prompt-caching).

## Anthropic Cache { #anthropic-cache }

Đối với nhà cung cấp Anthropic và nhà cung cấp tùy chỉnh tích hợp sử dụng giao thức Anthropic, **Nâng cao** xuất hiện bên dưới các khóa API. **Bộ nhớ đệm** được bật theo mặc định. Trong khi được bật, **Thời hạn lưu đệm** cung cấp **5m** và **1h**, với **1h** được chọn theo mặc định. Mỗi nhà cung cấp lưu các thay đổi ngay lập tức.

Tắt bộ nhớ cache bỏ qua điểm đánh dấu yêu cầu `cache_control` cấp cao nhất của Agora và giữ lại thời lượng đã chọn cho sau. Nó không vô hiệu hóa bộ nhớ đệm được thêm vào bởi một rơle. Khớp thời lượng với chính sách chuyển tiếp của bạn hoặc tắt điểm đánh dấu của Agora khi chuyển tiếp quản lý bộ nhớ đệm. Thay đổi nhà cung cấp tùy chỉnh sang giao thức khác ẩn các điều khiển này mà không xóa giá trị của chúng.

## Mô hình địa phương { #local-models }

Nhà cung cấp **Cục bộ** nhập các mô hình trò chuyện từ các tệp GGUF. Mỗi mục nhập có ID mô hình và bí danh, kích thước ngữ cảnh, nhiệt độ, P trên cùng và cài đặt mã thông báo đầu ra tối đa. Một máy chiếu thị giác tùy chọn (`.mmproj`) bổ sung hỗ trợ thị giác và được hiển thị trên hàng mô hình.

Sử dụng **Thời gian giữ mô hình khi rảnh** Trong Advanced để chọn thời gian một mô hình cục bộ không sử dụng được tải trước khi Agora dỡ hàng. Việc xóa một mục nhập cục bộ sẽ loại bỏ các bản sao của mô hình và máy chiếu do ứng dụng sở hữu. Khi chỉnh sửa thay thế hoặc loại bỏ máy chiếu, Agora sẽ loại bỏ bản sao máy chiếu cũ.

Việc xuất tùy chọn có thể bao gồm bí mật của nhà cung cấp, nhưng những bí mật đó không được mã hóa bên trong kho lưu trữ. Xem [Mô hình](models.md), [Mô hình cục bộ](local-model.md), [Nhập và xuất](import-export.md) và [Quyền riêng tư và bảo mật](privacy.md).
