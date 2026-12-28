# Model Context Protocol (MCP) { #model-context-protocol-mcp }

Agora może łączyć się ze zdalnymi serwerami MCP i udostępniać ich narzędzia modelom obsługującym wywołania narzędzi.

## Dodawanie serwera { #add-a-server }

1. Otwórz **Ustawienia → MCP**.
2. Wybierz **Dodaj serwer MCP**.
3. Wybierz **Streamable HTTP** lub **SSE**.
4. Wpisz nazwę wyświetlaną i adres serwera rozpoczynający się od http:// lub https://.
5. Dodaj tylko niestandardowe nagłówki HTTP wymagane przez serwer i zapisz ustawienia.

Obecnie używanym transportem jest Streamable HTTP. Opcja SSE umożliwia połączenie ze starszymi serwerami MCP.

Wartości własnych nagłówków są przechowywane tak samo jak klucze API. Zwykle są szyfrowane za pomocą AES-GCM z kluczem w Android Keystore. Starsze dane lub wartości zapisane po błędzie szyfrowania mogą pozostać jawne. Nagłówki mogą zawierać tokeny dostępu. Chroń urządzenie i eksportowane pliki oraz ogranicz nagłówki do wymaganych przez serwer.

## Łączenie i wykrywanie narzędzi { #connection-and-tool-discovery }

Po włączeniu serwera Agora łączy się z nim w tle. Możliwe stany to **Bezczynny**, **Łączenie**, **Połączono** i **Błąd połączenia**. Aby ponownie pobrać listę narzędzi, wybierz **Połącz ponownie** w menu serwera lub w edytorze.

Po udanym połączeniu Agora wyświetla narzędzia serwera. Każde wykryte narzędzie jest początkowo włączone. W edytorze możesz wyłączyć poszczególne narzędzia. Wyłączenie całego serwera blokuje wszystkie jego narzędzia, zachowując konfigurację.

Model ma do dyspozycji trzy stałe polecenia MCP.

- `mcp_list_servers` wyświetla włączone serwery wraz ze stałymi identyfikatorami, lokalnym stanem połączenia i liczbą dostępnych narzędzi. Obejmuje też serwery niedostępne i pozbawione narzędzi. Nie nawiązuje ani nie odświeża połączeń. Pomija adresy usług, nagłówki i szczegóły błędów.
- `mcp_search_tools` wyszukuje dostępne narzędzia i zwraca pełne schematy ich danych wejściowych.
- `mcp_call_tool` wywołuje wykryte narzędzie o dokładnym identyfikatorze `tool_id` z obiektem `arguments`. Serwer sprawdza argumenty właściwe dla danego narzędzia.

Domyślnie wyszukiwanie obejmuje wszystkie serwery. Nie trzeba wcześniej pobierać ich listy. Można używać słów kluczowych, przeglądać wyniki z pustym zapytaniem, filtrować według dokładnego `server_id` i przechodzić między stronami wyników.

Nieznany lub wyłączony serwer zwraca błąd `invalid_server`, a włączony serwer bez aktywnego połączenia zwraca `server_unavailable`. Jeśli połączony serwer nie ma pasujących narzędzi, wynikiem jest pusta strona. Wyszukiwanie ograniczone do jednego serwera nie rozszerza się samoczynnie na pozostałe. Wykrywać i wywoływać można tylko włączone narzędzia na połączonych serwerach.

Odczyt katalogu, wyszukiwanie i wywołania podlegają zwykłym zasadom obsługi narzędzi Agory. Wyniki pozostają w historii rozmowy. Zmiany serwerów lub list narzędzi zachowują trzy stałe definicje oraz wcześniejsze wyniki, dzięki czemu nadal można wykorzystać pamięć podręczną promptów. Dodanie polecenia wyświetlającego listę serwerów zmienia początek żądania tylko raz. Faktyczne wykorzystanie pamięci podręcznej zależy od dostawcy, modelu, promptu systemowego, okna kontekstu i czasu przechowywania.

## Edycja i usuwanie serwera { #edit-or-remove-a-server }

Dotknij serwera, aby zmienić transport, nazwę, adres URL, własne nagłówki i włączone narzędzia oraz sprawdzić stan połączenia. Z menu z trzema kropkami możesz połączyć się ponownie lub usunąć serwer.

Usunięcie serwera kasuje jego konfigurację i odbiera dostęp do jego narzędzi. Dotychczasowa historia rozmów zostaje zachowana.

## Bezpieczeństwo { #security }

Narzędzia MCP mogą wprowadzać zmiany w zewnętrznych systemach. Łącz się tylko z zaufanymi serwerami, przejrzyj ich narzędzia i ogranicz uprawnienia do niezbędnego minimum. Poza zaufaną siecią lokalną wybieraj HTTPS.

## Rozwiązywanie problemów { #troubleshooting }

### Błąd połączenia { #connection-error }

- Sprawdź, czy adres URL jest dostępny z urządzenia z Androidem.
- Upewnij się, że wybrany transport odpowiada konfiguracji serwera.
- Sprawdź nagłówki uwierzytelniania i dzienniki serwera.
- Po zmianie konfiguracji wybierz **Połącz ponownie**.

### Lista narzędzi jest pusta { #no-tools-appear }

- Upewnij się, że serwer jest włączony i ma stan **Połączono**.
- Połącz się ponownie, aby odświeżyć listę.
- W edytorze sprawdź, czy poszczególne narzędzia są włączone.

### Model nie otrzymuje narzędzia { #a-tool-is-not-offered-to-the-model }

Sprawdź, czy aktywny model i jego dostawca obsługują wywołania narzędzi. Upewnij się również, że włączono serwer i konkretne narzędzie.
