# Wyszukiwanie rozmów { #conversation-search }

W sekcji **Ustawienia → Wyszukiwanie rozmów** możesz włączyć dostęp do wcześniejszych rozmów oraz skonfigurować wyszukiwanie według słów kluczowych lub znaczenia.

## Dostęp { #access }

Opcja **Dostęp do przeszłych rozmów** jest domyślnie włączona. Wyłącz ją, aby narzędzie wyszukiwania rozmów nie mogło pobierać wcześniejszych treści na potrzeby modelu. Dostęp do pamięci aktywnej i zapisanej ma osobne ustawienia.

## Pamięć podręczna { #caching }

Opcja **Automatycznie buforuj nowe wiadomości** jest domyślnie włączona. Jeśli wybierzesz aktywny model osadzania, Agora będzie indeksować nowo zapisane wiadomości, które można wyszukać. Po zmianie aktywnego modelu uzupełni też brakujące wektory dla tego modelu, o ile automatyczne buforowanie pozostaje włączone.

Po wyłączeniu automatycznego buforowania nowe wiadomości czekają na ręczne uruchomienie indeksowania. Tylko wtedy widoczna jest opcja **Pokaż powiadomienie o braku buforowania**. Steruje ona przypomnieniami, z których można wybrać **Buforuj teraz**.

## Metody wyszukiwania { #search-methods }

Dla każdej z poniższych opcji możesz niezależnie wybrać **Słowa kluczowe** lub **Semantyczna (RAG)**.

- **Metoda wyszukiwania modelu** dotyczy wywołań narzędzia przez model.
- **Metoda wyszukiwania ręcznego** dotyczy paska wyszukiwania w panelu bocznym z rozmowami.

Wyszukiwanie semantyczne wymaga skonfigurowania co najmniej jednego modelu osadzania. Wyszukiwanie słów kluczowych działa również bez wektorów w pamięci podręcznej.

## Modele osadzania { #embedding-models }

Możesz dodać zdalną usługę osadzania lub zaimportować lokalny model GGUF. W danej chwili aktywny jest jeden model. W każdym wierszu zobaczysz, czy model działa lokalnie czy zdalnie i ile wiadomości ma już zapisane wektory.

Do lokalnego wyszukiwania tekstu w sekcji **Polecane modele** dostępne są EmbeddingGemma 300M, EmbeddingGemma 2 i Qwen3 Embedding 0.6B. Pobierz model z jego wiersza, zapisz ustawienia i wybierz go jako aktywny.

Wybierz **Buforuj**, aby uzupełnić brakujące wektory. Dopóki zadanie czeka w kolejce i nie zna dokładnej liczby wiadomości, widoczny jest stan wczytywania. Po rozpoczęciu pracy wiersz pokazuje postęp i liczbę pozostałych wiadomości dla bieżącego przebiegu aż do końcowej aktualizacji licznika i rejestru.

Po błędzie Agora zachowuje ostatnią wiarygodną liczbę pozostałych wiadomości i udostępnia przycisk **Ponów**. Po zakończeniu pracy pojawia się opcja **Buforuj ponownie**. Zanim pamięć podręczna modelu zostanie przebudowana, aplikacja poprosi o potwierdzenie. Przy włączonym automatycznym buforowaniu zmiana aktywnego modelu także może rozpocząć uzupełnianie braków.

Aby wstrzymać indeksowanie, wybierz **Zatrzymaj** w menu z trzema kropkami przy modelu lub w jego ustawieniach pamięci podręcznej. Istniejące wektory pozostaną zapisane. Wstrzymasz też automatyczne indeksowanie dla tego modelu na tym urządzeniu. Nie zmieni to innych modeli ani ogólnego ustawienia automatycznego buforowania. Wybierz **Buforuj**, aby wznowić pracę, lub **Buforuj ponownie**, aby zacząć od nowa.

Zdalny model osadzania otrzymuje tekst przeznaczony do wektoryzacji. Indeks i metadane pamięci podręcznej są zapisywane lokalnie.

## Zaawansowane ustawienia wyszukiwania { #advanced-retrieval }

Możesz ustawić następujące wartości.

- Zakres kontekstu od 4 do 32 kroków rozmowy.
- Liczbę zwracanych wyników od 5 do 30.
- Próg podobieństwa od 0 do 1, domyślnie 0,5.

Zobacz [Wektoryzacja i RAG](embedding.md), [Pamięć i pamięć podręczna](memory.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
