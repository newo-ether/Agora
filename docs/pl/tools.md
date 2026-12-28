# Narzędzia agenta { #agentic-tools }

Agora pozwala modelowi korzystać z narzędzi w kolejnych etapach generowania odpowiedzi.

## Dostępne funkcje { #available-capabilities }

W zależności od ustawień, wydania aplikacji i możliwości dostawcy model może mieć dostęp do następujących funkcji.

- Wyszukiwanie w sieci.
- Generowanie obrazów.
- Aktywna i zapisana pamięć.
- Wyszukiwanie we wcześniejszych rozmowach.
- Serwery MCP.
- Automatyzacja za pomocą zadań i pętli.
- Zdalne polecenia Conch lub SSH, zarządzanie długotrwałymi zadaniami, operacje na plikach i narzędzie `file_view_image`.
- Lokalna piaskownica z Linuksem (Alpine, Debian lub Ubuntu).

## Sterowanie telefonem { #phone-use }

W sekcji **Ustawienia → Narzędzia → Sterowanie telefonem** opcja **Maks. liczba zrzutów ekranu** ma domyślną wartość 3. Suwak pozwala wybrać od 1 do 16 obrazów. Za pozycją 16 znajduje się opcja **Bez limitu**.

Przy limicie liczbowym Agora wysyła tylko ostatnie zrzuty z wbudowanych narzędzi do sterowania telefonem. Opcja **Bez limitu** usuwa to ograniczenie liczby obrazów. Zmiany dotyczą nowych generowań. Obie opcje zachowują zrzuty w historii rozmowy. Nie wpływają na załączniki użytkownika, obrazy wygenerowane przez model ani obrazy z innych narzędzi.

## Pytania do użytkownika { #ask-user }

W ustawieniach interakcji możesz zdecydować, czy model może zadawać Ci pytania. Domyślnie pytanie wstrzymujące pracę modelu czeka na odpowiedź pięć minut. Suwak **Limit czasu** pozwala wybrać 1, 2, 5, 10, 15, 30 lub 60 minut. Ustawienie zapisuje się po zwolnieniu suwaka.

Cały zestaw pytań ma wspólny limit. Po jego upływie przesłane odpowiedzi zostają zachowane, a pozostałe pytania wracają do modelu bez odpowiedzi. Na pytania niewstrzymujące pracy możesz odpowiadać, gdy model kontynuuje zadanie. Zmiany dotyczą nowych generowań.

## Uprawnienia i ustawienia domyślne { #permissions-and-defaults }

Domyślnie włączone są wyszukiwanie w sieci, dostęp do pamięci aktywnej i zapisanej, dostęp do wcześniejszych rozmów oraz ogólne uprawnienie do powłoki. Wywołanie powłoki wymaga jeszcze skonfigurowanego urządzenia i podlega jego zasadom potwierdzania. Narzędzia automatyzacji są domyślnie wyłączone. Dostęp do MCP ustawiasz osobno dla każdego serwera i narzędzia.

Wywołania narzędzi i ich wyniki stają się częścią historii rozmowy i mogą być wysyłane do wybranego modelu w kolejnych etapach. Narzędzia zewnętrzne otrzymują argumenty potrzebne do wykonania danego wywołania. Sprawdź serwer i zakres uprawnień przed ich włączeniem.

Generowanie obrazów i wektoryzacja korzystają z danych dostępowych wybranych dostawców. Nie wymagają osobnego, wspólnego klucza do narzędzi. Zobacz [MCP](mcp.md), [Automatyzacja](automation.md), [Powłoka](shell.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
