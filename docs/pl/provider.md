# Dostawcy API { #api-providers }

Otwórz **Ustawienia → Dostawcy** i wybierz dostawcę, aby zmienić adres usługi, protokół lub dane logowania albo zarządzać modelami lokalnymi.

## Wbudowani dostawcy { #built-in-providers }

Agora zawiera konfiguracje dla OpenAI, Anthropic, Google Gemini, DeepSeek, DashScope/Qwen, OpenRouter, OpenCode Go, Groq, Ollama i modeli lokalnych. Dostawcy mogą zmieniać katalogi modeli i działanie swoich usług niezależnie od wersji aplikacji.

Jeśli nie podasz własnego adresu, w polu **Bazowy adres URL** zobaczysz domyślny adres zdalnego dostawcy. Gdy dostawca nie ma wbudowanego adresu, pole może zawierać jedynie podpowiedź. Wyczyszczenie pola przywraca adres domyślny, jeśli jest dostępny. Agora zapisuje zmiany po 500 ms przerwy w pisaniu. Nie musisz ich osobno zatwierdzać.

### Logowanie na konto { #account-sign-in }

Wybierz **ChatGPT Account** lub **DeepSeek Account**, aby zalogować się w danej usłudze. Konto ChatGPT zawsze korzysta z Responses API. Dostępne modele, poziomy rozumowania i poziomy usługi zależą od dostawcy i modelu. Opcja **Fast** zmienia poziom usługi niezależnie od intensywności rozumowania.

## Własni dostawcy { #custom-providers }

Własny serwer może używać protokołu zgodnego z OpenAI, Google lub Anthropic. Ustaw bazowy adres URL i protokół zgodnie z wymaganiami serwera. Agora pobiera katalog modeli zgodnie z wybranym protokołem. Jeśli serwer nie udostępnia katalogu, modele możesz dodać ręcznie.

Opcja **Responses API** przełącza żądania z Chat Completions na ścieżkę `/responses`. Jest dostępna dla wbudowanego dostawcy OpenAI oraz własnych dostawców korzystających z protokołu zgodnego z OpenAI.

## Klucze API { #api-keys }

Dla jednego dostawcy możesz zapisać kilka nazwanych kluczy API. Zaznacz pole wyboru obok klucza, który ma być aktywny. Każdy klucz możesz oddzielnie dodać, edytować i usunąć.

Agora zapisuje klucze w ustawieniach aplikacji, poza bazą rozmów Room. Mechanizm `SecretCrypto` zwykle szyfruje je za pomocą AES-256-GCM z kluczem w Android Keystore. Nadal odczytuje starsze wartości zapisane jawnie, a w razie błędu szyfrowania zapisuje wartość jawnym tekstem, aby jej nie utracić. Aplikacja przekazuje aktywny klucz tylko wtedy, gdy jest potrzebny, i tylko pod skonfigurowany adres. Zanim użyjesz własnego serwera, dokładnie sprawdź jego bazowy adres URL.

## Pamięć podręczna promptów OpenAI { #openai-prompt-caching }

W zwykłych turach rozmowy i przy wywołaniach narzędzi OpenAI oraz ChatGPT Account wysyłają ten sam identyfikator rozmowy jako `prompt_cache_key`. Dla własnego serwera zgodnego z OpenAI możesz zmienić to w sekcji **Zaawansowane → Pamięć podręczna**. Po wyłączeniu opcji Agora pomija ten klucz i zachowuje standardowy format wiadomości systemowej danego serwera.

W przypadku GPT-6.2 i nowszych modeli Agora umieszcza instrukcje przydatne w kolejnych turach na początku żądania jako wiadomość z rolą dewelopera. OpenAI i własne serwery z włączoną pamięcią podręczną używają tego układu w obu interfejsach API. Usługa decyduje, ile tokenów wykorzysta ponownie. Zmiana modelu, narzędzi lub początkowych instrukcji może ograniczyć liczbę takich tokenów. Zobacz [dokumentację pamięci podręcznej promptów OpenAI](https://developers.openai.com/api/docs/guides/prompt-caching).

## Pamięć podręczna Anthropic { #anthropic-cache }

W przypadku wbudowanego dostawcy Anthropic i własnych dostawców używających tego protokołu poniżej sekcji **Klucze API** znajduje się sekcja **Zaawansowane**. Opcja **Pamięć podręczna** jest domyślnie włączona. Możesz wybrać czas przechowywania **5m** lub **1h**. Domyślnie jest to godzina. Ustawienia są zapisywane natychmiast, osobno dla każdego dostawcy.

Wyłączenie opcji powoduje pominięcie znacznika `cache_control` na najwyższym poziomie żądania. Agora zapamięta wybrany czas. Serwer pośredniczący może nadal korzystać z własnej pamięci podręcznej. Dopasuj czas do zasad serwera lub wyłącz znacznik, jeśli serwer sam zarządza buforowaniem. Zmiana protokołu własnego dostawcy ukrywa te opcje, zachowując ich wartości.

## Modele lokalne { #local-models }

Dostawca lokalny umożliwia import modeli do rozmów z plików GGUF. Dla każdego modelu możesz ustawić identyfikator, alias, rozmiar kontekstu, temperaturę, Top P i maksymalną liczbę tokenów odpowiedzi. Opcjonalny projektor wizyjny (`.mmproj`) umożliwia analizę obrazów. Informacja o nim pojawia się przy modelu.

W sekcji **Zaawansowane** opcja **Przechowywanie nieaktywnego modelu** określa, po jakim czasie bezczynności Agora zwalnia pamięć zajmowaną przez model. Usunięcie wpisu usuwa kopie modelu i projektora przechowywane przez aplikację. Gdy zastępujesz projektor lub usuwasz go podczas edycji, Agora usuwa jego starą kopię.

Przy eksporcie możesz dołączyć poufne dane dostawców. W archiwum są przechowywane bez szyfrowania. Zobacz [Modele](models.md), [Modele lokalne](local-model.md), [Import i eksport](import-export.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
