# 자주 묻는 질문 { #frequently-asked-questions }

## 채팅 요청이 Agora 서버를 거쳐 전달되나요? { #does-agora-operate-a-chat-relay }

아니 대화는 로컬에 저장되며 채팅 요청은 장치에서 구성한 공급자 또는 엔드포인트로 이동합니다. Agora는 업데이트 확인, 명시적으로 제출된 등급 또는 충돌 보고서, 웹 검색, MCP, 임베딩, 이미지 서비스 및 원격 셸과 같은 다른 선택적/직접 네트워크 요청을 합니다. [개인정보 보호 및 보안](privacy.md) 참조.

## API 키는 어디에 저장됩니까? { #where-are-api-keys-stored }

비밀 설정은 일반적으로 Android 키 저장소가 지원하는 AES-256-GCM 봉투를 사용합니다. 레거시 값은 일반 텍스트로 허용되며 암호화 실패는 값을 잃지 않고 의도적으로 일반 텍스트로 돌아갑니다. 백업에 비밀을 포함하는 경우 해당 아카이브 내에서도 암호화되지 않습니다. 그에 따라 장치와 파일을 보호하십시오.

## 어떤 인터페이스 언어를 사용할 수 있습니까? { #which-interface-languages-are-available }

시스템 언어를 따르거나 **설정 → 언어**에서 직접 선택할 수 있습니다. [지원 언어 목록](language.md)에는 폴란드어도 포함됩니다. 번역되지 않은 페이지는 영어로 표시됩니다.

## 모델이 표시되지 않는 이유는 무엇인가요? { #why-is-a-model-missing }

**설정 → 모델**을 열고 공급자를 동기화하고 모델을 활성화합니다. 사용자 정의 모델을 수동으로 추가할 수도 있습니다. 공급자 자격 증명 및 기본 URL이 유효해야 합니다.

## Compact는 대화 기록에 어떤 영향을 주나요? { #how-does-compact-affect-my-history }

Compact는 원본 메시지를 삭제하지 않고 대화의 어느 부분까지 요약했는지 표시합니다. 일반 응답을 생성할 때와 마찬가지로 요약 중에 보내는 메시지는 대기열에 들어갑니다. 캡슐을 삭제하면 대화 내용은 그대로 유지되고 요약 경계가 이전 위치로 돌아갑니다. [컨텍스트](context.md)를 참고하세요.

## Conch는 항상 종단 간 암호화를 사용하나요? { #is-conch-always-end-to-end-encrypted }

Conch 장치에 API 키가 있는 경우에만. 인증된 Conch 요청은 서명된 키 교환 및 암호화된 요청 프로토콜을 사용합니다. 공백 키 서버는 응용 프로그램 계층에서 일반 JSON을 허용하며 URL이 HTTPS를 사용하는 경우에만 HTTPS에 의존합니다. [원격 셸(Conch)](shell.md) 참조.

## 모든 빌드에서 Alpine 샌드박스를 사용할 수 있나요? { #are-local-models-available-in-every-build }

네. Google Play와 F-Droid 버전 모두 로컬 모델과 선택 사항인 [Linux 샌드박스](sandbox.md)를 지원합니다. 샌드박스에 공유 저장소를 마운트하는 기능은 F-Droid 버전에서만 사용할 수 있습니다.

## 데이터를 어떻게 백업합니까? { #how-do-i-back-up-data }

**설정 → 데이터 관리**를 사용합니다. `.agora` 파일은 선택 가능한 카테고리와 선택적 비밀이 있는 ZIP 아카이브입니다. [가져오기 및 내보내기](import-export.md) 참조.
