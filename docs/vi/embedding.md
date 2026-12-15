# Mô hình nhúng và RAG { #embedding-rag }

Mô hình nhúng Chuyển đổi văn bản hội thoại thành vectơ được sử dụng bởi tìm kiếm hội thoại ngữ nghĩa. cấu hình chúng dưới **Cài đặt → Tìm kiếm cuộc trò chuyện**.

## Nhà cung cấp và cài đặt trước { #providers-and-presets }

Các cài đặt trước hiện có bao gồm:

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral: `mistral-embed`
- Ai: `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: OpenAI Embeding Model Routes
- Ollama, mô hình nhúng cục bộ hoặc điểm cuối tùy chỉnh

Nhúng từ xa sử dụng thông tin đăng nhập và URL cơ sở được định cấu hình cho nhà cung cấp đã chọn. Do đó, văn bản được gửi để nhúng sẽ rời khỏi thiết bị cho nhà cung cấp đó. Các nhúng cục bộ vẫn còn trên thiết bị.

## RAG Điều khiển { #rag-controls }

- Phạm vi ngữ cảnh: 4–32 bước hội thoại, trong các bước 4
- Số kết quả: 5–30, trong các bước 5
- Ngưỡng tương tự: 0-1 (mặc định 0.5)

Thay đổi mô hình nhúng có thể yêu cầu nội dung được lập chỉ mục hiện có phải được nhúng lại trước khi kết quả hoàn tất. Xem [Tìm cuộc trò chuyện](search.md) và [Quyền riêng tư và bảo mật](privacy.md).
