# Generowanie obrazów { #image-generation }

W sekcji **Ustawienia → Generowanie obrazów** wybierz skonfigurowaną parę `Provider:model` oraz domyślny rozmiar obrazu. Model możesz pobrać z katalogu lub dodać ręcznie, nawet jeśli nie jest włączony do zwykłych rozmów. Na liście w pierwszej kolejności pojawiają się modele obrazowe. Aby znaleźć pozostałe, wybierz **Pokaż wszystkie**.

Agora używa protokołu, bazowego adresu URL i danych dostępowych tego dostawcy. Nie zapisuje osobnego klucza ani adresu dla obrazów. Dostawcy zgodni z OpenAI korzystają ze ścieżki `/images/generations` oraz ze ścieżki `/images/edits` z danymi multipart. Dostawcy używający protokołu Google korzystają z natywnego wywołania Gemini `generateContent` z włączonym zwracaniem obrazów. Sama nazwa modelu nie świadczy o zgodności usługi. Natywny interfejs Imagen, asynchroniczne interfejsy poszczególnych dostawców oraz dowolne przepływy pracy ComfyUI działają według innych zasad.

## Tworzenie i edycja { #generation-and-editing }

Model wywołuje narzędzie `image_generate` z promptem. Przy edycji lub korzystaniu z obrazów referencyjnych może przekazać uporządkowaną tablicę `images` z wpisami w formacie `{ "server": "Local Sandbox", "path": "/absolute/image/path.png" }`. Może też wskazać nazwę włączonego urządzenia Conch. Wymaga to dostępu do odpowiedniej piaskownicy lub powłoki. Agora przyjmuje do dziesięciu obrazów referencyjnych. Wybrany model może mieć niższy limit.

Agora odczytuje pliki tak samo jak inne obrazy wejściowe i przygotowuje je za pomocą wspólnego modułu przetwarzania obrazów. W argumentach narzędzia nie trzeba umieszczać danych Base64. Usługi edycji zgodne z OpenAI mogą przyjąć maskę PNG. Jej wymiary muszą odpowiadać pierwszemu obrazowi referencyjnemu po przygotowaniu.

Wywołania zgodne z OpenAI obsługują opcjonalne parametry `size`, `n` (1–4), `quality`, `background`, `output_format`, `output_compression`, `input_fidelity`, `moderation` i starszy `response_format`. Dla lokalnej usługi można też podać `seed`. Agora pomija nieustawione parametry. Dopuszczalne wartości zależą od serwera i modelu.

W natywnych wywołaniach Gemini dostępne są `aspect_ratio` i `image_size`. Parametry OpenAI oraz `n > 1` zostaną odrzucone przed wysłaniem. Domyślny rozmiar `1024x1024` dotyczy usług zgodnych z OpenAI. Gemini zachowuje własne wartości domyślne, jeśli nie podasz jego parametrów.

Wynik narzędzia zachowuje wszystkie końcowe obrazy w kolejności zwróconej przez usługę. Obrazy pośrednie z procesu rozumowania Gemini są pomijane. Gdy lokalna piaskownica jest włączona, przygotowane pliki trafiają do `/home/agora/attachments/generated_…/`. Wynik zawiera kolejno nazwy serwerów, ścieżki, typy MIME, rozmiary plików i wymiary obrazów. Można ich użyć przy dalszej edycji lub pracy z plikami.

Jeśli wybrana piaskownica jest niedostępna, Agora zgłasza błąd jeszcze przed generowaniem. Nie zmienia samodzielnie miejsca zapisu. Na wygenerowanie i pobranie obrazów obowiązuje limit dziesięciu minut. Po błędzie dostawcy aplikacja nie wysyła drugiego płatnego żądania ze zmienionymi parametrami. Edycja zachowuje oryginały i multimedia już opublikowane w rozmowie.

## Lokalne usługi obrazowe i Qwen Image 2.1 { #local-image-services-and-qwen-image-21 }

Dodaj własnego dostawcę **OpenAI**. Podaj bazowy adres API usługi lokalnej, np. `http://<computer-address>:8000/v1`, i dokładny identyfikator modelu. Jeśli serwer nie wymaga uwierzytelniania, pozostaw pole klucza API puste. Agora pominie nagłówek Authorization. Podaj adres dostępny z telefonu. Na Androidzie `localhost` oznacza sam telefon. Następnie na ekranie generowania obrazów wybierz tego dostawcę i model.

Qwen Image 2.1 ma oficjalne integracje z Diffusers (`QwenImage21Pipeline`) i ComfyUI oraz opisaną w dokumentacji usługę vLLM-Omni. Przykład vLLM-Omni uruchamia usługę poleceniem `vllm serve Qwen/Qwen-Image-2.1 --omni --port 8091`. Usługa przyjmuje JSON pod adresem `/v1/images/generations` i dane multipart pod adresem `/v1/images/edits`. Obrazy zwraca w polu `data[].b64_json`. To przykład uruchomienia serwera. Agora sama nie wykonuje tego polecenia.

Przy edycji w przykładzie vLLM-Omni pole `image` powtarza się dla kolejnych plików, a Agora wysyła `image[]`. Przykład wymaga również `num_inference_steps=40` i zaleca `true_cfg_scale=1.0` w każdym żądaniu. Domyślne ustawienia serwera są inne. Przykład obsługuje najwyżej cztery obrazy referencyjne. Agora nie udostępnia obecnie tych dwóch parametrów próbkowania. Nawet gdy ścieżki API są identyczne, żądania mogą wymagać dostosowania.

Jednym ze sposobów połączenia jest **własny dostawca OpenAI w Agorze → adapter zgodności z API obrazów → vLLM-Omni**. Jako adres bazowy podaj `http://<phone-reachable-host>:<adapter-port>/v1`, a jako identyfikator modelu `Qwen/Qwen-Image-2.1`.

Adapter musi zamieniać uporządkowane pliki `image[]` na powtarzane pola `image`, dodawać opisane wartości próbkowania, przestrzegać limitu czterech obrazów i zachowywać odpowiedź `data[].b64_json`. Jeśli nie obsługuje masek lub innych opcji, powinien je jawnie odrzucać. Z adaptera można zrezygnować dopiero po sprawdzeniu, które pola przyjmuje dany serwer i jakie ma domyślne ustawienia próbkowania. Wybór adaptera, katalogu instalacji i portu nasłuchu zależy od konfiguracji serwera.

Sam serwer ComfyUI potrzebuje adaptera przepływu pracy. Adapter przesyła obrazy referencyjne przez `/upload/image`, wysyła przepływ pracy w formacie API do `/prompt`, śledzi historię tego zadania i pobiera wynik przez `/view`. Wczytanie modelu nie dodaje tras OpenAI `/images/*`. Para serwer i ścieżka wskazuje plik na konkretnym urządzeniu. Agora odczytuje plik i przesyła jego zawartość, więc serwer z GPU nie musi znać ścieżek na telefonie.

Oficjalna karta modelu pokazuje generowanie obrazów 2048 × 2048, edycję, ustawianie ziarna losowości i przezroczyste obrazy RGBA. Sprawdź pamięć GPU oraz zależności dla wybranego środowiska. Przykładowa konfiguracja vLLM-Omni wymaga kart NVIDIA, a pełną ocenę jakości obrazów pozostawia do dalszych testów. Sprawdź działanie na swoim sprzęcie.

Ogólne ustawienia jakości obrazów w Agorze wpływają na gotowy podgląd i obraz przekazywany do modelu. Aby zachować większe wymiary, wybierz wysoką jakość lub odpowiedni profil własny. Ekran ustawień Agory nie pobiera tego modelu, nie instaluje pakietów Pythona ani nie uruchamia serwera.

## Przepływ danych { #data-flow }

Skonfigurowany dostawca obrazów otrzymuje prompt, zawartość obrazów referencyjnych i wybrane parametry. Wygenerowane multimedia są zapisywane wraz z rozmową i wynikiem narzędzia. Przy odczycie obrazów referencyjnych Agora używa danych dostępowych wybranego, włączonego urządzenia. Dane uwierzytelniające dostawcy obrazów nie trafiają na serwery z plikami referencyjnymi ani pod zwrócone adresy obrazów. Zobacz [Prywatność i bezpieczeństwo](privacy.md).

Więcej informacji znajdziesz w dokumentacji [generowania obrazów OpenAI](https://developers.openai.com/api/docs/guides/image-generation) i [Gemini](https://ai.google.dev/gemini-api/docs/image-generation), na [karcie modelu Qwen Image 2.1](https://huggingface.co/Qwen/Qwen-Image-2.1), w [przykładzie konfiguracji vLLM-Omni](https://recipes.vllm.ai/Qwen/Qwen-Image-2.1) oraz w opisach [integracji z ComfyUI](https://comfy.org/qwen-image-2.1/) i [tras serwera ComfyUI](https://docs.comfy.org/development/comfyui-server/comms_routes).
