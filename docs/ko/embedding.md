# 임베딩 및 RAG { #embedding-rag }

임베딩 모델 대화 텍스트를 의미론적 대화 검색에서 사용하는 벡터로 변환합니다. **설정 → 대화 검색**에서 구성합니다.

## 공급자 및 사전 설정 { #providers-and-presets }

현재 사용 가능한 사전 설정은 다음과 같습니다.

- OpenAI: `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- 미스트랄: `mistral-embed`
- 항해 AI: `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow: `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter: OpenAI 임베딩 모델 경로
- Ollama, 로컬 임베딩 모델 또는 사용자 지정 끝점

원격 임베딩 선택된 공급자에 대해 구성된 자격 증명 및 기본 URL을 사용합니다. 따라서 임베딩을 위해 전송된 텍스트는 해당 공급자에 대한 장치를 떠납니다. 로컬 임베딩은 기기에 남아 있습니다.

## RAG 컨트롤 { #rag-controls }

- 컨텍스트 범위: 4~32개의 대화 단계, 4단계
- 결과 수: 5–30, 5단계
- 유사성 임계값: 0–1(기본값 0.5)

임베딩 모델을 변경하려면 결과가 완료되기 전에 기존 인덱싱된 콘텐츠를 다시 삽입해야 할 수 있습니다. [대화 검색](search.md) 및 [개인정보 보호 및 보안](privacy.md)를 참조하십시오.
