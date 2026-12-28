# Lokalna piaskownica { #local-sandbox }

Wbudowane środowisko PRoot pozwala uruchamiać polecenia Linuksa na urządzeniu. Do wyboru masz Alpine, Debiana i Ubuntu. Każda dystrybucja ma własny system plików i zainstalowane pakiety.

## Dostępność { #availability }

Wydania z Google Play i F-Droid zawierają tę samą piaskownicę z Linuksem. Włącz lokalną piaskownicę i użyj łączy do piaskownicy, aby udostępnić wybrane załączniki w katalogu `/home/agora/attachments`. Wybieranie plików nie wymaga uprawnienia do wszystkich plików. Tylko wydanie z F-Droid pozwala zamontować pamięć współdzieloną pod ścieżką `/mnt/shared`.

## Wybór i instalacja dystrybucji { #choose-and-install-a-distribution }

Otwórz **Ustawienia → Powłoka → Zarządzaj lokalną piaskownicą**. Jeśli wybrany system nie jest jeszcze zainstalowany, przejdź do **Środowisko → Dystrybucja** i wybierz Alpine, Debiana lub Ubuntu. Zmiana działa od razu i zostaje zapamiętana na tym urządzeniu. Domyślnym wyborem jest Alpine.

Sam wybór dystrybucji nie rozpoczyna pobierania. Dotknij wiersza **Zainstaluj**, aby pobrać i zainstalować wybrany system. W razie niepowodzenia na chwilę pojawi się komunikat z przyczyną. Wybierz ponownie **Zainstaluj**, aby spróbować jeszcze raz.

Gdy system będzie gotowy, wiersze konfiguracji znikną, a na ekranie zobaczysz panel zainstalowanej dystrybucji. Aby przejść z tego panelu do wyboru innej dystrybucji, najpierw zresetuj bieżące środowisko. Reset usuwa dany system i jego pakiety.

## Pakiety i pliki { #packages-and-files }

Panel wyświetla nazwę i wersję wybranej dystrybucji. Umożliwia instalowanie, usuwanie i aktualizowanie pakietów. Propozycje szybkiej instalacji używają nazw właściwych dla dystrybucji. W Alpine są to `apk` i `build-base`, a w Debianie i Ubuntu `apt` i `build-essential`. Zainstalowane pakiety należą do danej dystrybucji.

Wszystkie dystrybucje współdzielą katalog `/home/agora` wraz z załącznikami i plikami roboczymi. Zmiana dystrybucji nie kopiuje ani nie usuwa tych plików. Programy, środowiska wirtualne i skompilowane pliki wykonywalne mogą zależeć od konkretnej dystrybucji i wymagać ponownej instalacji w innej.

Panel podaje przybliżoną ilość prywatnej pamięci zajmowanej przez wybrany system i wspólny katalog domowy z załącznikami. Nie wlicza pamięci współdzielonej urządzenia. Piaskownica nie ma sztywnego limitu 2 GB. Dostępne miejsce zależy od wolnej przestrzeni na urządzeniu.

Opcja **Przeglądaj pliki** otwiera piaskownicę w systemowym menedżerze plików. W wydaniu z F-Droid możesz zamontować współdzielone pliki urządzenia w `/mnt/shared`. Włącz **Pamięć współdzielona**, przeczytaj ostrzeżenie i wybierz **Przyznaj dostęp do pamięci**. Po udzieleniu uprawnienia w Androidzie polecenia w piaskownicy będą mogły odczytywać i zmieniać te pliki.

## Resetowanie środowiska { #reset-an-environment }

Opcja **Resetuj środowisko** usuwa tylko system wybranej dystrybucji i zainstalowane w nim pakiety. Wspólny katalog domowy i pozostałe dystrybucje pozostają bez zmian. Usunięcia systemu nie można cofnąć. Aby zacząć od nowa, wybierz **Zainstaluj**.

## Granice izolacji { #security-boundary }

PRoot uruchamia programy i biblioteki Linuksa z użyciem jądra Androida. Nie tworzy osobnego jądra ani sprzętowej maszyny wirtualnej i nie daje uprawnień roota w Androidzie. Polecenia korzystają z dostępu przyznanego aplikacji. Na pobieranie plików i połączenia sieciowe mogą wpływać VPN, prywatny DNS, strony logowania do sieci i zasady pracy w tle Androida.

Zobacz [Narzędzia agenta](tools.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
