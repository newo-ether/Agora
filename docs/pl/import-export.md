# Import i eksport { #import-export }

Aby przenieść dane Agory lub utworzyć kopię zapasową, otwórz **Ustawienia → Kontrola danych**.

## Archiwa Agory { #agora-archives }

Plik `.agora` jest archiwum ZIP z oznaczeniem wersji formatu. Obecna wersja to 6. W zależności od wybranych kategorii archiwum może zawierać następujące dane.

- Rozmowy, przebiegi generowania, wiadomości, zadania, pętle i powiązania między nimi.
- Załączniki, multimedia z narzędzi i multimedia ze szkiców.
- Aktywną pamięć, zapisaną pamięć i umiejętności.
- Prompty systemowe.
- Ustawienia aplikacji oraz zaimportowaną własną czcionkę.
- Klucze API dostawców i inne dane poufne, tylko jeśli wybierzesz tę kategorię.

!!! warning "Chroń archiwa zawierające poufne dane"
    Dane poufne są zapisywane w archiwum bez szyfrowania. Podczas przechowywania i przesyłania pliku chroń go tak samo jak oryginalne dane dostępowe.

Przed importem archiwum Agory aplikacja wczytuje podgląd i pokazuje dostępne kategorie. Dla rozmów, pamięci, promptów systemowych, ustawień i kluczy API możesz niezależnie wybrać **Scal**, **Zastąp** albo **Pomiń**. Jeśli zainstalowana aplikacja nie obsługuje wersji archiwum, wyświetli błąd i zablokuje przycisk potwierdzenia importu.

Podczas wczytywania podglądu, importu i eksportu w formacie Agory zobaczysz okrągły wskaźnik postępu z napisem **Wczytywanie…**, **Importowanie…** lub **Eksportowanie…**. W tym oknie nie można anulować operacji.

## Import z ChatGPT i Claude { #chatgpt-and-claude-imports }

Możesz bezpośrednio zaimportować archiwa ZIP wyeksportowane z ChatGPT lub Claude. Sprawdź podgląd i wybierz rozmowy do zaimportowania.

- **Scal** zachowuje pozostałe rozmowy i dodaje wybrane rozmowy z archiwum.
- **Zastąp** usuwa wszystkie istniejące rozmowy i pozostawia tylko wybrane rozmowy z archiwum. Przed rozpoczęciem Agora ponownie prosi o potwierdzenie usunięcia danych.

Podczas tego importu pojawia się pasek postępu z wartością procentową. Operacji nie można w tym oknie anulować. W zależności od zawartości eksportu z Claude wpisy załączników mogą zawierać same metadane bez oryginalnych plików.

## Automatyczna kopia zapasowa { #automatic-backup }

WorkManager może okresowo tworzyć kopie zapasowe. Wybierz miejsce docelowe, harmonogram, kategorie danych i zasady przechowywania kopii. Android planuje pracę w tle zależnie od dostępnych zasobów. Ustawienia baterii i dostęp do pamięci mogą wpłynąć na czas wykonania.

Zobacz [Prywatność i bezpieczeństwo](privacy.md).
