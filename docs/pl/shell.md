# Zdalna powłoka { #remote-shell }

Otwórz **Ustawienia → Powłoka**, aby skonfigurować urządzenia Conch lub SSH do pracy z narzędziami agenta. Nadaj każdemu urządzeniu unikatową nazwę i wybierz **Zapisz**. Przy porównywaniu nazw Agora pomija spacje na początku i końcu oraz wielkość liter. Nazwa `Local Sandbox` jest zarezerwowana dla piaskownicy na urządzeniu. Aplikacja nie zapisze powtórzonej nazwy. Jeśli zamkniesz edytor bez zapisywania, nowe urządzenie nie powstanie.

## Conch { #conch }

Podaj adres URL serwera, opcjonalny klucz API oraz zasady potwierdzania poleceń. Jeśli ustawisz klucz API, Agora pobierze podpisany klucz publiczny serwera, uzgodni tymczasowy klucz współdzielony i będzie wysyłać uwierzytelnione żądania szyfrowane za pomocą AES-GCM. Przy pustym kluczu dane aplikacji mają postać jawnego JSON, a poufność podczas przesyłania zależy od HTTPS.

Polecenia uruchamiane na pierwszym planie stają się trwałymi zadaniami na serwerze. Agora czeka na wynik przez ograniczony czas. Po upływie tego czasu polecenie nadal działa, a aplikacja zwraca `job_id` bez ponownego uruchamiania polecenia. Za pomocą identyfikatora możesz sprawdzić stan, poczekać na wynik, zatrzymać zadanie lub potwierdzić odbiór. Narzędzia Conch obsługują też zdalny odczyt, zapis i edycję plików, wyszukiwanie nazw i treści za pomocą glob i grep oraz oglądanie obrazów.

## Przesyłanie plików { #file-transfers }

Narzędzie `file_transfer` kopiuje pojedynczy zwykły plik binarny lub tekstowy. Możesz kopiować między lokalną piaskownicą i urządzeniem Conch, między dwoma urządzeniami Conch albo do innej ścieżki na tym samym urządzeniu. Podaj jawnie `source_server`, `source_path`, `destination_server` i `destination_path`. Narzędzie nie obsługuje urządzeń SSH. Plik źródłowy pozostaje na miejscu, katalog docelowy musi już istnieć, a plik może mieć najwyżej 1 GiB.

Domyślnie nadpisywanie jest wyłączone. Przed przesłaniem Agora sprawdza źródło. Następnie weryfikuje prywatny plik tymczasowy po stronie docelowej i umieszcza go pod docelową nazwą w jednej niepodzielnej operacji. Jeśli system plików nie zapewnia wymaganej operacji z nadpisaniem lub bez niego, aplikacja zgłasza błąd. Wynik zawiera nazwy serwerów, ścieżki, liczbę bajtów i obie sumy SHA-256. Same dane pliku nie trafiają do kontekstu modelu. Nadal obowiązują reguły potwierdzania na urządzeniu docelowym.

Urządzenia Conch muszą udostępniać interfejs przesyłania plików. Starszy serwer zwróci informację o wymaganej aktualizacji. W razie utraty odpowiedzi po wysłaniu lub zatwierdzeniu pliku Agora sprawdza stan transferu przed jakąkolwiek kolejną próbą. Jeśli stan jest niedostępny, sprawdź katalog docelowy przed ponowieniem.

Anulowanie usuwa niezatwierdzone dane tymczasowe, o ile urządzenie jest osiągalne. Ukończony plik pozostaje w całości. Conch usuwa porzucone pliki tymczasowe po 15 minutach bezczynności i sprząta zarejestrowane pliki tymczasowe po ponownym uruchomieniu. Nagłe zakończenie procesu aplikacji może pozostawić lokalne pliki tymczasowe. Przesyłanie nie wznawia się po restarcie.

## SSH { #ssh }

Podaj host, port i nazwę użytkownika. Możesz użyć hasła albo wybrać **Klucz prywatny → Importuj klucz prywatny** i wczytać plik o rozmiarze do 256 KiB. Jeśli klucz jest zaszyfrowany, podaj jego hasło. Wybierz **Zweryfikuj i przypnij klucz hosta**, sprawdź odcisk klucza serwera, a następnie użyj **Zapisz**, aby zapisać urządzenie i dane uwierzytelniające. Przy kolejnych połączeniach klucz hosta musi zgadzać się z przypiętym kluczem.

Dane uwierzytelniające są przechowywane na urządzeniu w postaci zaszyfrowanej. Eksport samej struktury ustawień pomija hasła, klucze prywatne i ich hasła. Kopia `.agora` zawiera je tylko po wyraźnym włączeniu eksportu danych poufnych. Bezpośrednie połączenia SSH działają niezależnie od wspólnego serwera proxy HTTP Agory.

## Potwierdzanie poleceń { #confirmation }

Dla każdego serwera możesz wymagać potwierdzenia poleceń lub zezwalać na nie zawsze. Zarówno Conch, jak i SSH wymagają dużego zaufania. To uprawnienia zdalnego konta określają, jakie zmiany może wprowadzić model.

Zobacz [Narzędzia agenta](tools.md), [Serwer proxy](proxy.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
