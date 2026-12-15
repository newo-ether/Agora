# 이미지 생성 { #image-generation }

구성된 `Provider:model`와 기본 이미지 크기를 선택하려면 **설정 → 이미지 생성**를 엽니다. 일반 채팅이 활성화되지 않은 경우에도 모델을 동기화하거나 수동으로 추가할 수 있습니다. 선택기는 이미지 모델을 선호합니다. **모두 표시** 다른 이름을 다룬다.

Agora는 해당 공급자의 프로토콜, 기본 URL 및 자격 증명을 재사용합니다. 별도의 이미지 비밀 또는 엔드포인트가 저장되지 않습니다. OpenAI - 호환되는 제공자는 `/images/generations` 및 멀티파트 `/images/edits`를 사용합니다. Google-프로토콜 공급자는 이미지 출력이 활성화된 상태에서 네이티브 Gemini `generateContent`을 사용합니다. 이미지 모양의 모델 이름은 엔드포인트 호환성을 설정하지 않습니다. 네이티브 Imagen, 공급업체별 비동기 API 및 임의의 ComfyUI 워크플로는 동일한 프로토콜을 사용하지 않습니다.

## 생성 및 편집 { #generation-and-editing }

모델은 프롬프트와 함께 `image_generate`을 호출합니다. 참조 이미지를 편집하거나 사용하기 위해 `{ "server": "Local Sandbox", "path": "/absolute/image/path.png" }`의 순서 `images` 배열을 제공하거나 활성화된 Conch 장치의 이름을 지정할 수 있습니다. 해당 샌드박스 또는 셸 액세스를 사용하도록 설정해야 합니다. 최대 10개의 참조가 허용됩니다. 선택된 모델은 더 적은 수를 수용할 수 있습니다. 바이트는 기존 파일/이미지 인그레스를 통해 읽고 Agora의 공유 이미지 프로세서를 통해 준비됩니다. 도구 인수에서 base64로 표시할 필요가 없습니다. OpenAI 호환 편집 끝점에서 PNG 편집 마스크를 사용할 수 있습니다. 첫 번째 준비된 참조의 치수와 일치해야 합니다.

OpenAI 호환 통화는 선택적 `size`, `n` (1–4), `quality`, `background`, `output_format`, `output_compression`, `input_fidelity`, `moderation`, 레거시 `response_format`, 그리고 로컬 엔드포인트 `seed`를 지원합니다. 생략된 컨트롤은 생략됩니다. 지원되는 값은 엔드포인트/모델에 따라 다릅니다. 네이티브 Gemini 호출 대신 `aspect_ratio` 및 `image_size`을 노출시킵니다. OpenAI 통제 및 `n > 1`는 제출 전에 거부됩니다. 기본 `1024x1024` 크기는 OpenAI 호환 엔드포인트에 적용됩니다. Gemini는 자체 컨트롤이 제공되지 않는 한 기본 기본값을 유지합니다.

반환된 모든 최종 이미지는 소유 도구 결과에 따라 순서대로 유지됩니다. Gemini 생각 이미지는 제외됩니다. 로컬 샌드박스를 사용하면 준비된 출력이 `/home/agora/attachments/generated_…/` 아래에 기록됩니다. 결과에는 정렬된 서버/경로 참조, MIME 유형, 추가 편집 또는 파일 도구를 위한 크기 및 치수가 포함됩니다. 사용하지 않는 샌드박스는 스토리지를 자동으로 변경하는 대신 생성 전에 실패합니다. 생성 및 이미지 다운로드는 10분의 실행 예산을 유지합니다. 공급자 실패는 변경된 매개변수가 있는 두 번째 유료 요청을 트리거하지 않습니다. 원본 이미지와 이미 게시된 대화 미디어는 편집으로 덮어쓰지 않습니다.

## 지역 이미지 서비스 및 Qwen 이미지 2.1 { #local-image-services-and-qwen-image-21 }

로컬 서비스의 API 루트(예: `http://<computer-address>:8000/v1`)를 가리키는 사용자 지정 **OpenAI** 공급자를 추가하고 정확한 모델 ID를 추가합니다. 인증이 없는 서비스는 API 키를 비워 둘 수 있습니다. Agora는 가짜 키를 요구하는 대신 승인을 생략합니다. 전화에서 연결할 수 있는 주소를 사용하십시오. `localhost` Android에서는 컴퓨터가 아니라 전화를 의미합니다. 이 페이지에서 해당 공급자/모델을 선택합니다.

Qwen Image 2.1에는 공식 디퓨저 `QwenImage21Pipeline`와 ComfyUI 통합, 문서화된 vLLM-Omni 온라인 서비스가 있습니다. vLLM-Omni 레시피는 `vllm serve Qwen/Qwen-Image-2.1 --omni --port 8091`를 사용하고 JSON `/v1/images/generations` 플러스 멀티파트 `/v1/images/edits`를 노출시켜 `data[].b64_json`를 반환합니다. 이 명령어는 업스트림 서빙 옵션을 설명합니다. Agora 실행하지 않습니다.

문서화된 vLLM-Omni 요청은 Agora의 현재 OpenAI 요청과 다릅니다. Agora가 `image[]`를 보내는 동안 편집 필드 `image`를 반복합니다. 레시피는 또한 `num_inference_steps=40`가 필요하며 모든 요청에 `true_cfg_scale=1.0`를 권장합니다. 서버 기본값은 다르며 해당 레시피는 최대 4개의 참조를 허용합니다. Agora는 현재 이 두 샘플링 필드에 대한 제어권이 없습니다. 따라서 경로 이름만으로는 직접적인 호환성을 설정하지 않습니다.

구체적인 통합 경로는 **Agora 사용자 정의 OpenAI 제공자 → Images 호환 어댑터 → vLLM-Omni**입니다. 공급자 루트를 `http://<phone-reachable-host>:<adapter-port>/v1`로, 모델 ID를 `Qwen/Qwen-Image-2.1`로 설정합니다. 어댑터는 순서대로 `image[]` 업로드를 반복되는 `image` 필드에 매핑하고, 문서화된 샘플링 값을 삽입하고, 4-참조 바운드를 시행하고, `data[].b64_json` 응답을 유지해야 합니다. 마스크나 다른 컨트롤을 자동으로 폐기하는 것이 아니라 구현할 수 없는 다른 컨트롤을 명시적으로 거부해야 합니다. 선택한 백엔드의 허용 필드와 샘플링 기본값이 확인된 후에만 어댑터를 생략할 수 있습니다. 이 설명서에서는 어댑터 구현이 없으며 호스트 설치 디렉토리 또는 수신 포트가 선택됩니다.

RAW ComfyUI 서버는 대신 워크플로 어댑터가 필요합니다. `/upload/image`를 통해 참조를 업로드하고, API 형식 워크플로를 `/prompt`에 제출하고, 해당 프롬프트의 이력을 추적한 다음, `/view`를 통해 출력을 가져옵니다. 체크포인트를 적재하여 OpenAI `/images/*` 경로를 획득하지 않습니다. 샌드박스 서버/경로 쌍은 명명된 장치에서 입력 파일을 식별합니다. Agora는 GPU 호스트에 전화 경로를 전달하는 대신 해당 바이트를 읽고 업로드합니다.

공식 모델 카드는 2048×2048 생성, 이미지 편집, 시드 추론 및 투명한 RGBA 출력을 보여줍니다. 선택한 런타임에 대해 GPU 메모리 및 종속성을 확인해야 합니다. vLLM-Omni 레시피에는 NVIDIA GPU가 필요하며 전체 이미지 품질 자격이 보류 중입니다. 이러한 업스트림 예는 로컬 머신의 자격이 아닙니다. Agora의 공유 이미지 품질 설정은 여전히 완성된 미리보기/모델 입력 아티팩트를 제어합니다. 더 큰 출력을 유지할 때 높거나 적합한 사용자 설정을 선택하십시오. 모델 다운로드 없음, Python 패키지 설치 또는 서비스 시작은 Agora 설정에서 발생합니다.

## 데이터 흐름 { #data-flow }

프롬프트, 참조 이미지 바이트 및 선택한 매개변수가 구성된 이미지 공급자에게 전송됩니다. 생성된 미디어는 대화/도구 출력과 함께 저장됩니다. 참조 읽기 선택한 활성화된 장치의 자격 증명을 사용합니다. 이미지 제공자 자격 증명은 참조 서버 또는 반환된 이미지 URL로 전송되지 않습니다. [개인정보 보호 및 보안](privacy.md) 참조.

프로토콜 참조: [OpenAI 이미지 생성](https://developers.openai.com/api/docs/guides/image-generation), [Gemini 이미지 생성](https://ai.google.dev/gemini-api/docs/image-generation), [Qwen 이미지 2.1 모델 카드](https://huggingface.co/Qwen/Qwen-Image-2.1), [vLLM-Omni Qwen 이미지 2.1 레시피](https://recipes.vllm.ai/Qwen/Qwen-Image-2.1), [ComfyUI 통합](https://comfy.org/qwen-image-2.1/), [ComfyUI 서버 경로](https://docs.comfy.org/development/comfyui-server/comms_routes).
