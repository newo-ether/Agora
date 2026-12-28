# Pierwsze kroki { #getting-started }

Agora działa na Androidzie 8.0 i nowszych wersjach. Podczas konfiguracji możesz wybrać usługę zewnętrznego dostawcy lub model lokalny.

## Instalacja { #install }

Zainstaluj aplikację z F-Droid, Google Play lub z sekcji wydań w serwisie GitHub. Zarówno wersja z Google Play, jak i wersja z F-Droid zawierają opcjonalną [lokalną piaskownicę z Linuksem](sandbox.md).

## Pierwsza konfiguracja { #first-setup }

1. Otwórz panel boczny z listą rozmów i wybierz **Ustawienia**.
2. Otwórz sekcję **Dostawcy**. Zaloguj się na konto ChatGPT lub DeepSeek, wprowadź dane dostępowe do API dostawcy albo [skonfiguruj model lokalny](local-model.md). Możesz też zalogować się już na ekranie powitalnym.
3. W sekcji **Modele** zsynchronizuj listę modeli dostawców i włącz te, których chcesz używać.
4. Wróć do rozmowy i wybierz model na dolnym pasku.
5. Wyślij wiadomość.

Żądania trafiają bezpośrednio pod adres skonfigurowany dla wybranego dostawcy. Szczegóły znajdziesz w rozdziałach [Dostawcy API](provider.md), [Modele](models.md) oraz [Prywatność i bezpieczeństwo](privacy.md).

## Kompilacja ze źródeł { #build-from-source }

Projekt jest obecnie przeznaczony dla Android SDK 36. Skrypty kompilacji w repozytorium korzystają z JDK 21. Zainstaluj Android Studio oraz wymagane składniki Android SDK i NDK. Sprawdź bieżące wymagania w repozytorium i użyj skryptów z jego katalogu głównego. Starsze wersje SDK lub JDK mogą nie wystarczyć.

## Dalsza konfiguracja { #optional-setup }

- Dostosuj okno kontekstu i kompaktowanie w sekcji [Kontekst](context.md).
- Włącz [narzędzia zewnętrzne](tools.md).
- Zaimportuj model GGUF w sekcji [Modele lokalne](local-model.md).
- Dostosuj [wygląd](appearance.md) i [język](language.md) aplikacji.
