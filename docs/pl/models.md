# Modele { #models }

Otwórz **Ustawienia → Modele**, aby wybrać domyślny model i wskazać, z których skonfigurowanych modeli może korzystać Agora.

## Domyślny model { #default-model }

Ten wybór obowiązuje w rozmowach, w których nie określono innego modelu. Zarówno tutaj, jak i na liście modeli w rozmowie pojawiają się tylko włączone modele.

## Własne modele { #custom-models }

Jeśli dostawca nie zwraca potrzebnego identyfikatora, dodaj model ręcznie. Każdy wpis zawiera nazwę dostawcy, oryginalny identyfikator modelu w jego API i opcjonalny alias. Edytor przechowuje nazwę dostawcy i identyfikator oddzielnie. Jeśli nie ustawisz aliasu, Agora może sama dobrać czytelną nazwę.

Własne modele są pogrupowane według dostawców. Zaznacz lub odznacz pole obok modelu, aby go włączyć lub wyłączyć. Otwórz wpis, aby go zmienić lub usunąć.

## Pobrane modele { #fetched-models }

Wybierz **Synchronizuj ze wszystkimi dostawcami**, aby pobrać katalogi skonfigurowanych dostawców. Agora pomija nieskonfigurowanych dostawców. Dostępność synchronizacji zależy od usługi.

Po otwarciu ekranu synchronizacja uruchamia się automatycznie tylko wtedy, gdy konfiguracja dostawców zmieniła się od ostatniej pełnej próby. Po zakończeniu próby Agora zapisuje identyfikator konfiguracji z chwili rozpoczęcia, nawet jeśli część dostawców zwróciła błąd. Anulowanie nie powoduje zapisu. Aby spróbować ponownie bez zmiany ustawień, wybierz wiersz synchronizacji.

W ciągu 250 ms napis w tym wierszu zmienia się płynnie na **Synchronizowanie...** i pojawia się okrągły wskaźnik o średnicy 24 dp. Aplikacja wyświetla powiadomienie z wynikiem dopiero po zakończeniu synchronizacji.

Pobrane modele są pogrupowane według dostawców. Możesz szukać po nazwie dostawcy, identyfikatorze API, zapisanym aliasie albo nazwie dobranej automatycznie. Nazwa wyświetlana jest oddzielona od informacji o dostawcy i identyfikatorze API. Zaznacz model, aby udostępnić go do wyboru, lub otwórz edycję aliasu, aby zmienić jego nazwę.

Wyłączony model znika z listy wyboru. Usunięcie modelu dodanego ręcznie kasuje jego lokalną konfigurację. Obie operacje pozostawiają dane u dostawcy bez zmian. Zaimportowanymi plikami GGUF do rozmów zarządzasz w sekcji [Dostawcy](provider.md) po wybraniu dostawcy lokalnego.

## Nazwa dostawcy przy nazwie modelu { #provider-name-in-model-labels }

W oknie **Zmień nazwę** i w edytorze własnego modelu pod polem aliasu znajdziesz opcję **Pokaż nazwę dostawcy**. Po jej włączeniu pełna etykieta ma format `Nazwa modelu (Dostawca)`. Po wyłączeniu widzisz samą nazwę modelu. Możesz zmienić lub wyczyścić alias niezależnie od tego ustawienia. Na listach pogrupowanych według dostawców nadal widać oddzielne etykiety grup.

Wybierz **Zapisz**, aby zachować alias i ustawienie widoczności dostawcy. Anulowanie, cofnięcie się lub zamknięcie okna odrzuca obie zmiany. Przy nowych modelach nazwa dostawcy jest domyślnie widoczna. Podczas aktualizacji Agora jednorazowo dobiera ustawienie dla każdego istniejącego modelu tak, aby zachować jego dotychczasowy wygląd. To ustawienie trafia do kopii zapasowej.

Zobacz też [Dostawcy API](provider.md) i [Generowanie](generation.md).
