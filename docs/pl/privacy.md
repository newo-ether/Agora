# Prywatność i bezpieczeństwo { #privacy-security }

W Agorze możesz korzystać z własnych kluczy API. Aplikacja wysyła żądania z urządzenia bezpośrednio do skonfigurowanego dostawcy, serwera modelu lub narzędzia. Agora nie prowadzi serwera pośredniczącego w rozmowach.

## Dane przechowywane na urządzeniu { #data-stored-on-the-device }

Rozmowy, drzewa wiadomości, zadania, pętle, wpisy pamięci, prompty, załączniki i multimedia narzędzi są przechowywane w bazach danych i plikach zarządzanych przez Agorę. Zwykłe ustawienia trafiają do preferencji Androida.

Poufne ustawienia są zazwyczaj szyfrowane za pomocą AES-256-GCM z kluczem przechowywanym w Android Keystore. Aplikacja nadal odczytuje starsze wartości zapisane jawnym tekstem. Gdy szyfrowanie się nie powiedzie, zapisuje wartość jawnie, aby jej nie utracić.

Wyczyszczenie danych aplikacji lub odinstalowanie Agory usuwa dane zarządzane przez aplikację. Kopie mogą pozostać w kopii zapasowej Androida lub w wyeksportowanym archiwum.

## Piaskownica z Linuksem i pamięć współdzielona { #linux-sandbox-and-shared-storage }

Instalacja opcjonalnej piaskownicy wymaga pobrania systemu plików Linuksa. Menedżery pakietów łączą się ze skonfigurowanymi repozytoriami. Wybrane pliki można skopiować do piaskownicy bez dostępu do wszystkich plików.

Tylko wersja z F-Droid pozwala zamontować pamięć współdzieloną. Jeśli włączysz tę funkcję i przyznasz uprawnienie w Androidzie, polecenia będą mogły odczytywać, zmieniać i usuwać pliki w `/mnt/shared`. Wyniki poleceń mogą trafić do skonfigurowanego modelu, a polecenia korzystające z sieci mogą wysyłać pliki do innych miejsc. Aby odebrać dostęp, wyłącz montowanie w ustawieniach piaskownicy lub cofnij uprawnienie w Androidzie.

## Kiedy dane opuszczają urządzenie { #when-data-leaves-the-device }

Zakres połączeń zależy od używanych funkcji.

- Żądania dotyczące rozmów, tytułów, transkrypcji, obrazów i wektoryzacji otrzymuje dostawca wybranego modelu.
- Zapytania wyszukiwania w sieci trafiają do wybranej usługi wyszukiwania.
- Wywołania MCP trafiają do włączonych serwerów MCP.
- Operacje Conch i SSH są kierowane do skonfigurowanych urządzeń.
- Funkcja zdalnego dostępu wysyła żądania, odpowiedzi i wybrane pliki do skonfigurowanego komputera z Filo. Pobiera z niego historię i wskazane obrazy.
- OpenAI i ChatGPT Account otrzymują identyfikator rozmowy jako klucz pamięci podręcznej promptów. Własne serwery OpenAI otrzymują go przy włączonej pamięci podręcznej.
- Włączone sprawdzanie aktualizacji pobiera informacje o wydaniach przy uruchamianiu aplikacji, najwyżej raz dziennie.
- Opcjonalny formularz opinii przekazuje na adres `https://newoether.com/api/rating` tylko przesłaną przez Ciebie ocenę, imię, adres e-mail i komentarz.
- Po awarii jeden raport jest zapisywany lokalnie. Przy następnym uruchomieniu możesz zgodzić się na wysłanie śladu stosu, wersji aplikacji i Androida, producenta i modelu urządzenia, czasu zdarzenia oraz ograniczonego zestawu znaczników diagnostycznych na adres `https://newoether.com/crash`.

Raporty o awariach nie są wysyłane automatycznie. Nie zawierają treści rozmów, danych logowania ani identyfikatorów urządzenia. Agora nie zbiera ogólnych statystyk użytkowania ani telemetrii.

## Kopie zapasowe i dane poufne { #backups-and-secrets }

Eksport `.agora` tworzy archiwum ZIP. Jeśli wyraźnie dołączysz klucze API lub inne poufne dane, zostaną zapisane w archiwum bez szyfrowania. Chroń dostęp do pliku i usuwaj niepotrzebne kopie.

## Proxy i ochrona transmisji { #proxy-and-transport }

Skonfigurowany serwer proxy obsługuje ruch wspólnego klienta HTTP. Bezpośrednie połączenia SSH, lokalne uruchamianie modeli i sieć procesów piaskownicy działają osobno. Nadal liczą się ochrona TLS i wiarygodność serwera docelowego. Szyfrowanie w warstwie aplikacji Conch wymaga klucza API. Przy pustym kluczu Conch używa jawnego JSON i polega na HTTPS w celu ochrony przesyłanych danych.

Przed wysłaniem poufnych treści sprawdź adresy usług, certyfikaty serwerów, warunki dostawców i uprawnienia narzędzi.
