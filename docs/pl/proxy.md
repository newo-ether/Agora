# Serwer proxy { #network-proxy }

W sekcji **Ustawienia → Proxy** możesz skierować ruch wspólnego klienta HTTP Agory przez wybrany serwer proxy.

## Zakres działania { #scope }

Ustawienie proxy obejmuje te połączenia, które używają wspólnego klienta HTTP. Mogą to być żądania do dostawców, synchronizacja modeli, wyszukiwanie w sieci, MCP przez HTTP, sprawdzanie aktualizacji oraz wysyłanie zatwierdzonych przez Ciebie opinii i raportów o awariach.

Poniższe działania nie korzystają automatycznie z tego ustawienia.

- Bezpośrednie połączenia SSH.
- Lokalne uruchamianie modeli za pomocą llama.cpp.
- Procesy i połączenia sieciowe wewnątrz piaskownicy Alpine.

Serwer docelowy może nadal widzieć metadane ruchu. To, jakie dane może zobaczyć operator proxy, zależy od szyfrowania połączenia.

## Uwierzytelnianie i wyjątki { #authentication-and-bypass }

Ustaw typ serwera proxy, nazwę hosta i port. W razie potrzeby podaj nazwę użytkownika, hasło i obsługiwane przez aplikację reguły pomijania proxy. Przed rozpoczęciem pracy przetestuj połączenie. Hasło serwera proxy trafi do eksportu tylko wtedy, gdy wyraźnie zaznaczysz kategorię z danymi poufnymi i kluczami API.

Zobacz [Prywatność i bezpieczeństwo](privacy.md).
