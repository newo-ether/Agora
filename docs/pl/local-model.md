# Modele lokalne { #local-models }

Agora importuje modele językowe GGUF i uruchamia je na urządzeniu za pomocą llama.cpp.

## Import { #import }

Otwórz **Ustawienia → Dostawcy**, wybierz dostawcę lokalnego i zaimportuj plik GGUF. Agora kopiuje plik do własnej pamięci. Jeśli model na to pozwala, możesz też dołączyć plik projekcji multimodalnej. Zaimportowany model jest automatycznie włączany. Wybierzesz go w sekcji **Ustawienia → Modele** lub bezpośrednio w rozmowie.

W edytorze modelu lokalnego lub podczas pierwszej konfiguracji wybierz **Polecane modele**. Dotknij ikony pobierania, aby rozpocząć. Dotknięcie pierścienia wstrzymuje pobieranie. Ikona odtwarzania pozwala je wznowić, a × usuwa częściowo pobrany plik.

Do wyboru są Qwen3.5 (0.8B, 2B, 4B), Gemma 4 (E2B IT, E4B IT) i MiniCPM5 (1B, 2B). Na urządzeniu z niewielką ilością pamięci zacznij od Qwen3.5 0.8B lub MiniCPM5 1B. W przypadku Qwen3.5 i Gemma 4 zaznacz **mmproj** przed pobieraniem, aby dołączyć zgodny projektor do obsługi obrazów. Rozmiar i postęp pobierania obejmą oba pliki. Jeśli chcesz używać tylko tekstu, pozostaw to pole niezaznaczone.

## Konfiguracja i użycie { #configure-and-use }

Dostępny kontekst i możliwości generowania zależą od pliku GGUF oraz wolnej pamięci urządzenia. Większe modele i dłuższy kontekst wymagają więcej pamięci RAM. Przy jej niedoborze model może działać wolno lub nie uruchomić się.

## Usuwanie { #delete }

Usunięcie zaimportowanego modelu usuwa plik GGUF i powiązany plik projekcji przechowywane przez Agorę. Plik źródłowy poza pamięcią zarządzaną przez aplikację pozostaje na miejscu.

Zobacz [Modele](models.md), [Generowanie](generation.md) oraz [Prywatność i bezpieczeństwo](privacy.md). Lokalne uruchamianie modeli przez llama.cpp działa niezależnie od opcjonalnej piaskownicy z Linuksem.
