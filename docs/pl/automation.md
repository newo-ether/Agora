# Automatyzacja { #automation }

Agora obsługuje zapisane **zadania** oraz **pętle** powiązane z konkretnymi rozmowami. W sekcji **Ustawienia → Automatyzacja** możesz określić uprawnienia modelu i zasady działania w tle na Androidzie.

## Zadania { #tasks }

Otwórz **Zadania** w menu aplikacji, aby tworzyć zapisane prompty i nimi zarządzać. Zadanie zawiera nazwę i prompt. Możesz też wskazać inny model i sposób uruchamiania. Dostępne jest uruchamianie ręczne, jednorazowe, codzienne, cotygodniowe, comiesięczne, coroczne lub według własnego pięciopolowego harmonogramu cron.

Wybierz **Uruchom teraz**, aby wykonać zadanie bez czekania na wyznaczony termin. Każde uruchomienie tworzy wpis w historii ze stanem i powiązaną rozmową. Po wyłączeniu harmonogramu nadal możesz uruchamiać zadanie ręcznie. Termin zadania jednorazowego musi przypadać w przyszłości.

## Pętle w rozmowach { #conversation-loops }

Pętla należy do jednej rozmowy i rozpoczyna kolejne generowanie po wybranym czasie. W każdym cyklu może dodawać prompt. Ze względów bezpieczeństwa obowiązuje maksymalna liczba cykli. W jednej rozmowie może działać tylko jedna pętla naraz.

## Narzędzia { #tools }

Opcja **Dostęp do zadań i pętli** jest domyślnie wyłączona. Po jej włączeniu model może tworzyć i usuwać zadania, wyświetlać ich listę oraz uruchamiać i zatrzymywać pętlę w bieżącej rozmowie. Agora ponownie sprawdza uprawnienie przy wykonywaniu narzędzia. Po wyłączeniu dostępu nawet wcześniej zaproponowane wywołanie nie zmieni ustawień automatyzacji.

!!! warning "Zmiany harmonogramu"
    Włącz ten dostęp tylko wtedy, gdy chcesz zezwolić modelowi na zmianę zapisanych harmonogramów. Zaplanowany prompt może w tle wysyłać żądania do dostawców i korzystać z włączonych narzędzi.

## Działanie w tle { #background-execution }

Aby oszczędzać baterię, Agora domyślnie używa alarmów o przybliżonym czasie wykonania. Android może opóźnić uruchomienie zadania lub pętli.

Opcja **Dokładne wykonywanie** pozwala korzystać z dokładnych alarmów. Na Androidzie 12 i nowszych wersjach po jej włączeniu może otworzyć się systemowy ekran uprawnień **Alarmy i przypomnienia**. Jeśli odmówisz dostępu lub później go cofniesz, Agora wyłączy tę opcję i wróci do przybliżonych terminów.

Wiersz **Optymalizacja baterii** pokazuje, czy Android stosuje optymalizację do Agory. Dotknij go, aby otworzyć ogólne ustawienia optymalizacji baterii w Androidzie. Aplikacja odświeża stan po otwarciu ekranu lub powrocie do niego. Nie występuje samodzielnie o wyłączenie optymalizacji.

Dokładne alarmy i wyłączenie optymalizacji baterii mogą poprawić niezawodność zadań w tle. Nadal obowiązują ograniczenia sieci, producenta urządzenia i systemu Android.

## Niezawodność { #reliability }

Zadania i pętle korzystają z tego samego mechanizmu generowania co zwykłe rozmowy. Podczas pracy automatyzacji widać stałe powiadomienie. Jeśli w docelowej rozmowie trwa już generowanie, automatyzacja zgłasza zajętość i nie uruchamia drugiego generowania w tej rozmowie.
