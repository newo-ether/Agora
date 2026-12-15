# 圖像生成 { #image-generation }

開啟**設定 → 圖像生成**，選擇已設定的 `服務商:模型` 和預設尺寸。模型即使沒有啟用於普通聊天，也可以從服務商同步或手動新增。選擇器優先顯示圖像模型；其他名稱可透過**顯示全部**選擇。

Agora 重複使用所選服務商的協定、Base URL 和認證資訊，不另存一套圖像金鑰或端點。OpenAI 相容服務商使用 `/images/generations` 和 multipart `/images/edits`；Google 協定服務商使用開啟圖像輸出的 Gemini 原生 `generateContent`。模型名看起來像圖像模型，不代表端點相容。Imagen 原生介面、廠商非同步介面和任意 ComfyUI 工作流使用不同協定。

## 生成與編輯 { #generation-and-editing }

模型透過 `image_generate` 提交提示詞。編輯或參考已有圖片時，可傳入有序的 `images` 數組，例如 `{ "server": "Local Sandbox", "path": "/absolute/image/path.png" }`，也可指定已啟用的 Conch 裝置。對應的沙盒或 Shell 權限必須開啟。最多接受十張參考圖；具體模型可能有更低上限。圖片透過現有檔案/圖像入口讀取，並經過 Agora 共用圖像處理器，無需在工具參數中放入 Base64。OpenAI 相容編輯介面還可使用 PNG 蒙版，其尺寸必須與第一張處理後的參考圖相同。

OpenAI 相容呼叫支援可選的 `size`、`n`（1–4）、`quality`、`background`、`output_format`、`output_compression`、`input_fidelity`、`moderation`、舊式 `response_format` 和本機端點的 `seed`。未提供的控制項不傳送；支援值由端點和模型決定。Gemini 原生呼叫改用 `aspect_ratio`、`image_size`；提交前會拒絕 OpenAI 專用參數和 `n > 1`。預設 `1024x1024` 僅用於 OpenAI 相容介面；Gemini 未指定專用選項時使用原生預設值。

傳回的最終圖片按順序儲存在所屬工具結果中，不包含 Gemini 的思考中間圖片。啟用 Local Sandbox 時，處理後的結果寫入 `/home/agora/attachments/generated_…/`；工具傳回有序的伺服器/路徑、MIME 類型、檔案大小和尺寸，供後續編輯或檔案工具使用。沙盒不可用時會在生成前失敗，不會悄悄更換儲存位置。生成和下載保留十分鐘執行預算。服務商失敗時，不會自動修改參數再發起一次付費生成。編輯不會覆蓋參考圖或已發布的對話媒體。

## 本機圖像服務與 Qwen Image 2.1 { #local-image-services-and-qwen-image-21 }

新增自訂 **OpenAI** 服務商，Base URL 指向本機服務的 API 根路徑，例如 `http://<電腦位址>:8000/v1`，並新增該服務的準確模型 ID。無認證服務可將 API Key 留空；Agora 會省略 Authorization，不需要偽造金鑰。位址必須能從手機存取：Android 上的 `localhost` 指手機自身。隨後在圖像生成設定中選擇該服務商與模型。

Qwen Image 2.1 官方提供 Diffusers `QwenImage21Pipeline`、ComfyUI 整合，以及已有文件的 vLLM-Omni 線上服務。vLLM-Omni 配方使用 `vllm serve Qwen/Qwen-Image-2.1 --omni --port 8091`，提供 JSON `/v1/images/generations` 和 multipart `/v1/images/edits`，傳回 `data[].b64_json`。這條指令僅說明上游服務方式，Agora 不會執行它。

文件中的 vLLM-Omni 請求與 Agora 目前 OpenAI 請求有差異：編輯介面重復使用 `image` 欄位，Agora 則傳送 `image[]`；配方要求每次顯式傳送 `num_inference_steps=40`，並推薦 `true_cfg_scale=1.0`。伺服器端預設值不同，該配方最多接受四張參考圖。Agora 目前沒有這兩個采樣欄位的控制項，因此路由名一致還不能證明能夠直連。

可審查的接入路徑是：**Agora 自訂 OpenAI 服務商 → Images 相容適配器 → vLLM-Omni**。服務商根位址填 `http://<手機可達主機>:<適配器連接埠>/v1`，模型 ID 填 `Qwen/Qwen-Image-2.1`。適配器需將有序 `image[]` 上傳映射為重復的 `image` 欄位，注入上述采樣值，限制四張參考圖，並保留 `data[].b64_json` 傳回結構。不能實現的蒙版或其他控制項應明確拒絕，不能靜默丟棄。只有實際核驗後端接受的欄位和采樣預設值後，才能省去適配器。本文不選定適配器實現、主機安裝目錄或監聽連接埠。

原生 ComfyUI 則需要工作流適配器：透過 `/upload/image` 上傳參考圖，向 `/prompt` 提交 API 格式工作流，跟蹤該 prompt 的歷史，再透過 `/view` 取回輸出。載入權重不會自動新增 OpenAI `/images/*` 路由。沙盒伺服器/路徑描述的是對應裝置上的輸入檔案；Agora 讀取位元組後上傳，不會把手機路徑直接交給 GPU 主機。

官方模型卡演示了 2048×2048 生成、圖片編輯、固定種子和透明 RGBA 輸出。依賴與顯存應按實際執行時核驗；vLLM-Omni 配方要求 NVIDIA GPU，並明確說明完整圖像品質驗證仍待完成。這些上游例子不代表本機已經驗證。Agora 的圖像品質設定仍控制完成後的預覽/模型輸入圖片；需要保留大尺寸結果時，選擇高品質或合適的自訂設定。設定頁不會下載權重、安裝 Python 包或啟動服務。

## 資料流 { #data-flow }

提示詞、參考圖位元組和所選參數會傳送給設定的圖像服務商，生成媒體隨對話和工具結果儲存在裝置上。參考圖讀取使用對應已啟用裝置的認證資訊；圖像服務商金鑰不會傳送給參考圖伺服器或傳回圖片的下載 URL。詳見[隱私與安全](privacy.md)。

協定來源：[OpenAI 圖像生成](https://developers.openai.com/api/docs/guides/image-generation)、[Gemini 圖像生成](https://ai.google.dev/gemini-api/docs/image-generation)、[Qwen Image 2.1 模型卡](https://huggingface.co/Qwen/Qwen-Image-2.1)、[vLLM-Omni Qwen Image 2.1 配方](https://recipes.vllm.ai/Qwen/Qwen-Image-2.1)、[ComfyUI 整合](https://comfy.org/qwen-image-2.1/)及 [ComfyUI 服務路由](https://docs.comfy.org/development/comfyui-server/comms_routes)。
