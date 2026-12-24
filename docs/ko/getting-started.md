# 시작하기 { #getting-started }

Agora에는 Android 8.0 이상이 필요합니다. 설정하는 동안 호스팅 제공업체 또는 로컬 모델을 선택합니다.

## 설치 { #install }

F-Droid, Google Play 또는 GitHub의 릴리스 페이지에서 Agora를 설치합니다. 배포처에 따라 사용할 수 있는 기능이 다릅니다. F-Droid 버전에는 Alpine 샌드박스가 내장되어 있습니다.

## 초기 설정 { #first-setup }

1. 대화 창을 열고 **설정**을 선택합니다.
2. **제공자** 메뉴를 엽니다. **ChatGPT 계정** 또는 **DeepSeek 계정**으로 로그인하거나 API 제공업체의 인증 정보를 입력합니다. 로컬 모델을 설정하려면 [로컬 모델](local-model.md)을 참조하세요. 계정 로그인은 시작 화면에서도 사용할 수 있습니다.
3. **모델**을 열고 공급자 모델을 동기화하고 사용하려는 모델을 활성화합니다.
4. 대화로 돌아가 하단 막대에서 모델을 선택합니다.
5. 메시지를 보냅니다.

요청은 선택한 공급자에 대해 구성된 엔드포인트로 직접 이동합니다. [API 제공업체](provider.md), [모델](models.md), [개인정보 보호 및 보안](privacy.md)을 검토한다.

## 소스에서 빌드합니다 { #build-from-source }

현재 프로젝트는 Android SDK 36을 대상으로 하며 JDK 21과 함께 저장소 빌드 워크플로를 사용합니다. Android Studio 및 필요한 Android SDK/NDK 구성 요소를 설치해야 합니다. 이전 SDK/JDK 기준선을 가정하는 대신 저장소 지침을 따르고 루트 빌드 스크립트를 사용하십시오.

## 선택적 설정 { #optional-setup }

- [컨텍스트](context.md) 아래에서 컨텍스트 및 Compact을 구성합니다.
- [도구 호출](tools.md) 아래의 외부 도구를 활성화합니다.
- [로컬 모델](local-model.md)에서 GGUF 모델을 가져옵니다.
- [모양](appearance.md) 및 [언어](language.md)에서 언어와 모양을 구성합니다.
