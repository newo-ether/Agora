# Generowanie { #generation }

Otwórz **Ustawienia → Generowanie**, aby ustawić domyślne parametry żądań. W poszczególnych rozmowach możesz zmienić te wartości.

## Podstawowe parametry { #common-parameters }

- Temperatura wpływa na losowość odpowiedzi.
- Top P ogranicza zbiór kandydatów według ich łącznego prawdopodobieństwa.
- Top K ogranicza liczbę rozważanych tokenów, jeśli model obsługuje ten parametr.
- Maksymalna liczba tokenów wyjściowych ogranicza długość generowanej odpowiedzi.
- Kary za częstotliwość i obecność pomagają ograniczać powtórzenia, jeśli model je obsługuje.

Agora wysyła tylko parametry obsługiwane przez wybrany protokół dostawcy.

## Myślenie { #thinking }

Włącz budżet myślenia i określ liczbę tokenów lub wybierz dostępny poziom rozumowania. Możliwe poziomy to **Minimalny**, **Niski**, **Średni**, **Wysoki**, **xHigh** i **Maks.** Dostępność zależy od dostawcy i modelu. Adapter dostawcy może pominąć nieobsługiwaną opcję lub przeliczyć ją na obsługiwany parametr.

## Poziom usługi zgodnej z OpenAI { #openai-compatible-service-tier }

W zgodnych usługach możesz wybrać **Wyłączone**, **Auto**, **Domyślny**, **Flex** lub **Fast**. Dostawca określa dostępność, czas oczekiwania i sposób rozliczania poszczególnych poziomów.

## Jakość obrazów { #image-quality }

Ustawienie **Jakość obrazów** dotyczy nowych obrazów przygotowywanych przez Agorę dla modelu. Obejmuje załączniki, obrazy z narzędzi, wygenerowane grafiki, zrzuty ekranu telefonu, strony PDF i klatki filmów. Możesz wybrać profil lekki (1024 px, JPEG 75), zrównoważony (2048 px, JPEG 80, domyślny), wysoki (4096 px, JPEG 95) lub własny.

W profilu własnym możesz ustawić dłuższy bok od 128 do 8192 px i jakość JPEG od 1 do 100. Zmiany są zapisywane od razu. Przełączanie profili zachowuje własne wartości. Obrazy z przezroczystością są zapisywane jako PNG. Agora nie powiększa istniejących obrazów rastrowych.

Zmiana jakości dotyczy dalszego przetwarzania. Gotowe załączniki, historia oraz żądania oczekujące w kolejce lub ponawiane zachowują wcześniejsze dane obrazów. Podczas przetwarzania serii stron PDF lub klatek filmu obowiązuje jakość wybrana na początku. Obrazy z sesji zdalnych zachowują dane w otrzymanej postaci.

## Powiązane ustawienia { #related-settings }

Limit tokenów i kompaktowanie skonfigurujesz w sekcji [Kontekst](context.md). Ustawienia tytułów znajdziesz w sekcji [Generowanie tytułów](title-generation.md), a ustawienia tworzenia obrazów w sekcji [Generowanie obrazów](image-generation.md).

## Załączniki { #attachments }

W sekcji **Generowanie → Załączniki** wybierz osobne ustawienia domyślne dla zdjęć, filmów, dokumentów PDF i innych plików. Przytrzymaj miniaturę w szkicu wiadomości, aby zmienić sposób wysłania danego załącznika. W WebUI możesz też kliknąć prawym przyciskiem lub nacisnąć Shift+F10. Dotknięcie lub kliknięcie lewym przyciskiem otwiera podgląd.

Osadzony film jest wysyłany jako klatki bez dźwięku, a osadzony PDF jako obrazy wybranych stron. Łącze do piaskownicy przekazuje ścieżkę i informacje o pliku. Narzędzia mogą wtedy odczytać cały oryginał, także pominięte strony i ścieżkę dźwiękową. Gdy zmieni się dostęp do piaskownicy, sprawdź oznaczone załączniki przed wysłaniem. Wyłączenie piaskownicy zachowuje preferencje i ogranicza nowe załączniki do obsługiwanych form osadzania treści.
