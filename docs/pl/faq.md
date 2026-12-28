# Częste pytania { #frequently-asked-questions }

## Czy Agora pośredniczy w wysyłaniu wiadomości? { #does-agora-operate-a-chat-relay }

Nie. Rozmowy są zapisywane lokalnie, a urządzenie wysyła żądania bezpośrednio do skonfigurowanego dostawcy lub serwera. Inne funkcje mogą osobno korzystać z sieci. Dotyczy to m.in. sprawdzania aktualizacji, wysyłania zatwierdzonych przez Ciebie opinii i raportów o awariach, wyszukiwania w sieci, MCP, wektoryzacji, usług obrazowych i zdalnej powłoki. Zobacz [Prywatność i bezpieczeństwo](privacy.md).

## Gdzie są przechowywane klucze API? { #where-are-api-keys-stored }

Agora zwykle szyfruje poufne ustawienia za pomocą AES-256-GCM z kluczem przechowywanym w Android Keystore. Nadal potrafi odczytać starsze wartości zapisane jawnym tekstem. W razie błędu szyfrowania zapisuje wartość jawnym tekstem, aby jej nie utracić. Jeśli dołączysz poufne dane do kopii zapasowej, w archiwum również nie będą zaszyfrowane. Zadbaj o ochronę urządzenia i pliku.

## Jakie języki interfejsu są dostępne? { #which-interface-languages-are-available }

Możesz używać języka systemu lub wybrać język w sekcji **Ustawienia → Język**. Na [liście dostępnych języków](language.md) jest też polski. Strony podręcznika bez tłumaczenia otwierają się po angielsku.

## Dlaczego modelu nie ma na liście? { #why-is-a-model-missing }

Otwórz **Ustawienia → Modele**, zsynchronizuj listy dostawców i włącz wybrany model. Własny model możesz też dodać ręcznie. Sprawdź dane logowania i bazowe adresy URL dostawców.

## Jak kompaktowanie wpływa na historię rozmowy? { #how-does-compact-affect-my-history }

Kompaktowanie dodaje widoczne podsumowanie, które wyznacza nową granicę kontekstu. Zachowuje oryginalne wiadomości. Podczas tworzenia podsumowania możesz wysyłać kolejne wiadomości do kolejki. Po usunięciu podsumowania znów obowiązuje poprzednia granica kontekstu. Zobacz [Kontekst](context.md).

## Czy Conch zawsze zapewnia szyfrowanie od końca do końca? { #is-conch-always-end-to-end-encrypted }

Tylko wtedy, gdy dla urządzenia Conch ustawiono klucz API. Uwierzytelnione żądania korzystają z podpisanej wymiany kluczy i szyfrowania przewidzianego w protokole Conch. Przy pustym kluczu serwer przyjmuje jawny JSON w warstwie aplikacji. Wtedy transmisję chroni wyłącznie HTTPS, o ile używa go adres serwera. Zobacz [Konfiguracja powłoki](shell.md).

## Czy piaskownica Alpine jest dostępna w każdym wydaniu? { #are-local-models-available-in-every-build }

Tak. Wersje z Google Play i F-Droid obsługują modele lokalne oraz opcjonalną [piaskownicę z Linuksem](sandbox.md). Tylko wersja z F-Droid pozwala zamontować pamięć współdzieloną w piaskownicy.

## Jak utworzyć kopię zapasową? { #how-do-i-back-up-data }

Otwórz **Ustawienia → Kontrola danych** i wybierz eksport. Plik `.agora` jest archiwum ZIP. Możesz wybrać kategorie danych i zdecydować, czy dołączyć poufne informacje. Zobacz [Import i eksport](import-export.md).
