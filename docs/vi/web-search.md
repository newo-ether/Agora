# Tìm kiếm trên web { #web-search }

Mở **Cài đặt → Tìm kiếm Web** để chọn phần phụ trợ tìm kiếm và đếm kết quả.

Nếu nhà cung cấp hỗ trợ dịch vụ tìm kiếm của riêng mình, bạn cũng có thể sử dụng nó từ trường thông báo. **Tìm kiếm OpenAI** Sử dụng phản hồi, bao gồm cả tài khoản ChatGPT. **Tìm kiếm DeepSeek** Có sẵn cho tài khoản DeepSeek và DeepSeek. **Tìm kiếm Google** Sử dụng nối đất Gemini. Mỗi công tắc được gắn nhãn điều khiển tìm kiếm của nhà cung cấp đó riêng biệt với công cụ Chung **Tìm kiếm Web**.

## Nhà cung cấp { #providers }

Agora Hỗ trợ Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG, và DuckDuckGo. Hầu hết yêu cầu thông tin đăng nhập; SearXNG Yêu cầu URL cá thể. DuckDuckGo và EXA hoạt động mà không có khóa API. Theo mặc định, Agora cố gắng trích xuất kết quả từ DuckDuckGo. EXA cung cấp điểm cuối MCP công khai không yêu cầu khóa.

Tìm kiếm trên web được bật theo mặc định. Số kết quả mặc định là 5 và có thể được đặt từ 1–10.

## Exa { #exa }

Exa Là một API tìm kiếm thần kinh trả về các điểm nổi bật hơn là các đoạn mã đơn giản. Truy vấn được gửi dưới dạng cả văn bản tìm kiếm và mục tiêu xếp hạng, và mỗi điểm nổi bật của kết quả sẽ trở thành mô tả mà mô hình nhìn thấy.

- Các tìm kiếm **Không cần khóa.** đi đến điểm cuối MCP công khai của Exa (`https://mcp.exa.ai/mcp`) như một cuộc gọi công cụ `web_search_exa`, không cần thông tin đăng nhập. Điểm cuối trả lời là một luồng sự kiện có khối văn bản liệt kê `Title:`, `URL:`, `Published:`, `Author:` và `Highlights:` cho mỗi kết quả, được phân tách bằng `---`.
- **Có khóa.** Một khóa từ [dashboard.exa.ai](https://dashboard.exa.ai) chuyển nhà cung cấp đó sang điểm cuối REST (`https://api.exa.ai/search`) với `x-api-key`, yêu cầu nội dung `highlights` trực tiếp dưới dạng JSON.

Cả hai đường dẫn giới hạn kết quả đến số lượng được cấu hình cục bộ.

## DeepSeek { #deepseek }

DeepSeek Search là API tìm kiếm độc lập của DeepSeek dành cho LLM, được tính phí theo từng yêu cầu. Nhập khóa API DeepSeek trong Cài đặt Tìm kiếm Web. Dịch vụ này tách biệt với công tắc **DeepSeek Search** của nhà cung cấp trong trường tin nhắn.

Yêu cầu được gửi tới `POST https://api.deepseek.com/v1/tools/search` với `query` và `count` đã cấu hình (1–10). Số kết quả được giới hạn cục bộ; mô tả gửi cho mô hình dùng `summary`, hoặc `snippet` khi `summary` trống.

## Luồng dữ liệu { #data-flow }

Các truy vấn được gửi trực tiếp đến nhà cung cấp tìm kiếm đã chọn. Các đoạn mã và liên kết được trả về có thể được lưu trữ trong cuộc trò chuyện dưới dạng dữ liệu công cụ và được gửi đến mô hình trò chuyện trong vòng lặp tác nhân. Chính sách, hạn ngạch và tính khả dụng của nhà cung cấp nằm ngoài Agora và có thể thay đổi.

Xem [Gọi công cụ](tools.md) và [Quyền riêng tư và bảo mật](privacy.md).
