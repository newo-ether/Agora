# Wyszukiwanie w sieci { #web-search }

W sekcji **Ustawienia → Wyszukiwanie w sieci** wybierz usługę wyszukiwania i liczbę wyników.

Przy polu wiadomości możesz też włączyć wyszukiwanie po stronie dostawcy, jeśli jest dostępne. **Wyszukiwanie OpenAI** korzysta z Responses API, także na koncie ChatGPT. **Wyszukiwanie DeepSeek** jest dostępne w usługach DeepSeek i DeepSeek Account. **Wyszukiwanie Google** korzysta z wyników Google w Gemini. Każdy z tych przełączników działa niezależnie od ogólnego narzędzia **Wyszukiwanie w sieci**.

## Dostawcy { #providers }

Agora obsługuje Brave, Kagi, Serper, Tavily, Exa, DeepSeek, SearXNG i DuckDuckGo. Większość wymaga danych dostępowych. W przypadku SearXNG trzeba podać adres własnej instancji. DuckDuckGo i Exa działają bez klucza API. Domyślnie Agora próbuje odczytać wyniki z serwisu DuckDuckGo. Exa udostępnia publiczny serwer MCP.

Wyszukiwanie w sieci jest domyślnie włączone. Możesz ustawić od 1 do 10 wyników. Domyślna liczba to 5.

## DeepSeek { #deepseek }

Samodzielne API wyszukiwania DeepSeek (`https://api.deepseek.com/v1/tools/search`) wymaga klucza API z [platform.deepseek.com](https://platform.deepseek.com/api_keys). Możesz podać osobny klucz w ustawieniach wyszukiwania lub włączyć opcję **Użyj zapisanego klucza DeepSeek**, aby korzystać z aktywnego klucza dostawcy modeli DeepSeek. Osobny klucz pozostaje zapisany. Jeśli włączysz tę opcję i aktywny klucz dostawcy przestanie być dostępny, Agora nie przełączy się samoczynnie na osobny klucz. Samo zalogowanie się na konto DeepSeek nie zastępuje klucza API.

Ogólne narzędzie wyszukiwania z tym dostawcą działa z dowolnym modelem rozmowy. Osobny przełącznik **Wyszukiwanie DeepSeek** przy polu wiadomości dotyczy narzędzia uruchamianego przez dostawcę i dostępnego tylko dla modeli DeepSeek. DeepSeek pobiera opłaty za udane żądania do API wyszukiwania. Ceny i operatory zapytań znajdziesz w [przewodniku DeepSeek Search & Fetch](https://api-docs.deepseek.com/guides/search/).

## Exa { #exa }

Exa wykorzystuje wyszukiwanie neuronowe i zwraca wybrane fragmenty stron. Zapytanie służy zarówno jako wyszukiwany tekst, jak i kryterium ustalania kolejności wyników. Model widzi wybrane fragmenty jako opis wyniku.

- **Bez klucza.** Agora wywołuje narzędzie `web_search_exa` na publicznym serwerze MCP usługi Exa (`https://mcp.exa.ai/mcp`). Nie wymaga to danych dostępowych. Serwer zwraca strumień zdarzeń, w którym blok tekstowy zawiera pola `Title:`, `URL:`, `Published:`, `Author:` i `Highlights:`. Poszczególne wyniki są oddzielone ciągiem `---`.
- **Z kluczem.** Po podaniu klucza z [dashboard.exa.ai](https://dashboard.exa.ai) Agora korzysta z płatnego interfejsu REST (`https://api.exa.ai/search`). Przekazuje klucz w nagłówku `x-api-key` i pobiera `highlights` bezpośrednio w formacie JSON.

W obu wariantach Agora ogranicza liczbę wyników lokalnie do wybranej wartości.

## Przepływ danych { #data-flow }

Zapytania trafiają bezpośrednio do wybranej usługi wyszukiwania. Zwrócone fragmenty i linki mogą zostać zapisane w rozmowie jako dane narzędzia oraz wysłane do modelu podczas dalszej pracy agenta. Zasady, limity i dostępność poszczególnych usług ustalają ich dostawcy i mogą je zmieniać.

Zobacz [Narzędzia agenta](tools.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
