# Rozmowy { #conversations }

Agora zapisuje rozmowy w postaci drzewa wiadomości. Gdy zmienisz wcześniejszą wiadomość lub ponownie wygenerujesz odpowiedź, powstanie nowa gałąź. Poprzednia pozostanie dostępna.

## Tworzenie rozmów i nawigacja { #create-and-navigate }

W panelu bocznym możesz tworzyć, wyszukiwać, przypinać, archiwizować i usuwać rozmowy oraz zmieniać ich tytuły. Jeśli wiadomość ma kilka odpowiedzi, użyj przycisków zmiany gałęzi, aby przełączać się między nimi.

Przewiń rozmowę, aby odsłonić przyciski po prawej stronie. Środkowe strzałki przenoszą między Twoimi wiadomościami. Wybierz **Więcej → Nawigacja po wiadomościach**, aby przejść do dowolnej wiadomości, także do odpowiedzi. Wybrana wiadomość na chwilę się podświetli.

Przy bardzo długim tekście opcja **Odczytaj całą wiadomość** otwiera ten sam panel co przytrzymanie dymku i wybranie **Zaznacz tekst**. Użyj opcji **Kopiuj** w tym panelu, aby skopiować całą wiadomość.

## Wysyłanie i generowanie { #send-and-generate }

Na dolnym pasku możesz wybrać model i sprawdzić szacowane wykorzystanie kontekstu. Podczas generowania odpowiedzi lub kompaktowania przycisk zmienia się w **Zatrzymaj**, gdy nie masz przygotowanego tekstu ani załącznika. Gdy masz coś do wysłania, przycisk **Wyślij** dodaje treść do kolejki. Agora wysyła ją automatycznie po zakończeniu bieżącego generowania.

Limity i kompaktowanie długich rozmów skonfigurujesz w sekcji **Ustawienia → Kontekst**. Zobacz [Kontekst](context.md).

## Tytuły i prompty { #titles-and-prompts }

Możesz włączyć [automatyczne generowanie tytułów](title-generation.md). Rozmowa może dziedziczyć domyślny [prompt systemowy](system-prompts.md) lub korzystać z wybranego przez Ciebie promptu.

## Załączniki { #attachments }

Do wiadomości możesz dołączyć obsługiwane obrazy, filmy, dokumenty PDF i inne pliki. Ich przetwarzanie zależy od możliwości dostawcy oraz włączonych modeli transkrypcji i generowania obrazów.

## Rozmowy głosowe { #voice-calls }

Użyj przycisku połączenia głosowego, aby rozmawiać na głos. Podczas transkrypcji możesz mówić dalej. Jeśli rozpoznawanie wciąż trwa, Agora dołączy dalszą wypowiedź do tej samej tury. Gdy asystent czyta odpowiedź, aplikacja sprawdza, czy próbujesz mu przerwać, zanim wyśle następną wypowiedź. Słuchawki mogą ograniczyć echo z głośnika.

## Zdalny dostęp { #remote }

Połącz się z komputerem, na którym działa [Filo](https://github.com/newo-ether/filo), aby otworzyć obsługiwaną sesję, np. Codex lub Claude. Stan **Online** oznacza, że Agora może połączyć się z usługą. Jeśli sesja udostępnia tylko historię, możesz ją czytać, a sterowanie pozostaje w pierwotnym kliencie.

- Panel **Pytanie do użytkownika** pojawia się nad polem wiadomości. Wybierz opcję lub wpisz odpowiedź. Przycisk **Wyślij** przekazuje odpowiedź, a **Pomiń** pozostawia pytania bez odpowiedzi. Podczas przesyłania na wybranym przycisku obraca się wskaźnik. Odpowiedź zapisana w historii jest tylko do odczytu.
- Kapsułka **Do zrobienia** pokazuje plan bieżącej tury, a **Cel** opisuje cel całego wątku. Dotknij jednej z nich, aby zobaczyć szczegóły. Jeśli agent nie przekazał planu, możesz zobaczyć sam cel. Lista kontrolna przesłana zwykłym tekstem pozostaje częścią rozmowy.
- W sesjach obsługujących przesyłanie plików możesz wybrać zdjęcie lub plik albo wkleić obraz do pola wiadomości. Sprawdź podgląd przed wysłaniem. Na komputer trafi oryginalny plik.
- Aby wyświetlać obrazy generowane przez Codex, używaj Filo 0.5.1 lub nowszego i zachowaj zapisany obraz na komputerze. Dotknij obrazu, aby go powiększyć. W szczegółach narzędzia PowerShell w sesji Claude zobaczysz polecenie w formie kodu, a pod nim wynik.
