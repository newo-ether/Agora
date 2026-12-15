# 生成參數 { #generation }

開啟**設定 → 生成參數**設定預設請求參數；對話級覆蓋可替換這些預設值。

## 常用參數 { #common-parameters }

- 溫度控制隨機性。
- Top P 限制累計概率品質。
- Top K 在服務商支援時限制候選 Token。
- 最大輸出 Token 限制回復長度。
- 頻率懲罰和存在懲罰在支援時降低重復。

Agora 只會按所選服務商協定傳送受支援的參數。

## 思考 { #thinking }

可啟用思考預算並選擇 Token 預算，或選擇模型支援的推理等級：**Minimal、Low、Medium、High、xHigh、Max**。不同服務商與模型的支援不一致。

## OpenAI 相容服務層級 { #openai-compatible-service-tier }

相容端點可選 **Off、Auto、Default、Flex、Fast**。是否可用、延遲與計費由服務商決定。

## 圖像品質 { #image-quality }
圖像品質作用於 Agora 新處理的模型輸入圖片，包括附件、工具圖片、生成圖片、Phone 截圖、PDF 頁面和影片幀。可選輕量（最長邊 1024 px、JPEG 75）、均衡（2048 px、JPEG 80，預設）、高清（4096 px、JPEG 95）或自訂。自訂最長邊範圍為 128 至 8192 px，JPEG 品質為 1 至 100。設定即時儲存，切換預設會保留自訂值。透明圖片使用 PNG，已有柵格圖片不會被放大。

修改品質只影響後續處理。已完成的附件、歷史圖片以及排入佇列或重試中的請求繼續使用原有圖片位元組。PDF 和影片批次沿用開始處理時的設定。Remote 工作階段圖片保留收到的原始位元組。

## 相關設定 { #related-settings }

上下文與 Compact 請在[上下文](context.md)中設定。
