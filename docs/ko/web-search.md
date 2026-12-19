# 웹 검색 { #web-search }

검색 백엔드 및 결과 수를 선택하려면 **설정 → 웹 검색**를 엽니다.

공급자가 자체 검색 서비스를 지원하는 경우 메시지 필드에서도 사용할 수 있습니다. **OpenAI 검색** ChatGPT 계정을 포함한 응답을 사용합니다. **DeepSeek 검색** DeepSeek 및 DeepSeek 계정에서 사용할 수 있습니다. **Google 검색**는 Gemini 접지를 사용합니다. 레이블이 지정된 각 스위치는 해당 공급자의 검색을 일반 **웹 검색** 도구와 별도로 제어합니다.

## 제공자 { #providers }

Agora 용감한, 가기, 세르페르, 타빌리, Exa, DeepSeek, SearXNG, DuckDuckGo를 지지한다. 대부분 자격 증명이 필요합니다. SearXNG에는 인스턴스 URL이 필요합니다. DuckDuckGo 및 Exa는 API 키 없이 작동합니다. 기본적으로 Agora는 DuckDuckGo에서 결과를 추출하려고 합니다. EXA는 키가 필요하지 않은 공용 MCP 엔드포인트를 제공합니다.

웹 검색은 기본적으로 활성화되어 있습니다. 기본 결과 카운트는 5이며 1-10에서 설정할 수 있습니다.

## Exa { #exa }

Exa은 일반 스니펫이 아닌 페이지 하이라이트를 반환하는 신경 검색 API입니다. 쿼리는 검색 텍스트와 순위 목표로 전송되며 각 결과의 하이라이트는 모델이 보는 설명이 됩니다.

- **키가 없는 경우.** 검색은 자격 증명이 필요하지 않은 `web_search_exa` 도구 호출로 Exa의 공용 MCP 엔드포인트(`https://mcp.exa.ai/mcp`)로 이동합니다. 엔드포인트는 텍스트 블록에 `---`로 구분된 각 결과에 대해 `Title:`, `URL:`, `Published:`, `Author:` 및 `Highlights:`를 나열하는 이벤트 스트림으로 응답합니다.
- **키가 있는 경우.** [dashboard.exa.ai](https://dashboard.exa.ai)의 키는 해당 공급자를 `x-api-key`와 함께 청구된 REST 엔드포인트(`https://api.exa.ai/search`)로 전환하여 `highlights` 콘텐츠를 JSON으로 직접 요청합니다.

두 경로 모두 결과를 로컬로 구성된 개수로 제한합니다.

## DeepSeek { #deepseek }

DeepSeek Search는 DeepSeek가 LLM을 위해 제공하는 독립 검색 API이며 요청당 과금됩니다. 웹 검색 설정에서 DeepSeek API 키를 입력하세요. 메시지 필드의 공급자 제공 **DeepSeek Search** 스위치와는 별개입니다.

요청은 `query`와 설정된 `count`(1–10)를 `POST https://api.deepseek.com/v1/tools/search`로 보냅니다. 결과 수는 로컬에서 상한으로 제한되며, 각 결과는 `summary`를 우선 모델 설명으로 사용하고 `summary`가 비어 있으면 `snippet`을 사용합니다.

## 데이터 흐름 { #data-flow }

쿼리는 선택한 검색 공급자에게 직접 전송됩니다. 반환된 스니펫과 링크는 대화에 도구 데이터로 저장되고 에이전트 루프 동안 채팅 모델로 전송될 수 있습니다. 공급자 정책, 할당량 및 가용성은 Agora 외부에 있으며 변경될 수 있습니다.

[도구 호출](tools.md) 및 [개인정보 보호 및 보안](privacy.md)를 참조하십시오.
