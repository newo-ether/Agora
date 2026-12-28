# Kontekst { #context }

Ustawienia kontekstu określają, ile historii rozmowy model otrzyma przy generowaniu odpowiedzi i co zrobi Agora, gdy ta historia zbliży się do limitu tokenów.

## Okno kontekstu { #context-window }

**Domyślne okno kontekstu** określa limit tokenów. Globalne ustawienia obejmują wartości od **4K** do **1M** tokenów. Początkowa wartość po instalacji to **256K**.

Do limitu wlicza się cała treść żądania widoczna dla dostawcy. Obejmuje ona instrukcje systemowe, definicje włączonych narzędzi, tekst załączników lub zapisaną transkrypcję obrazów oraz wybraną gałąź rozmowy. Agora szacuje ich rozmiar lokalnie, a następnie wybiera najnowsze pełne wiadomości, które zmieszczą się w oknie. Wywołania narzędzi i ich wyniki pozostają razem.

Wskaźnik na dolnym pasku rozmowy pokazuje szacowane wykorzystanie okna. Dostawca może policzyć tokeny inaczej ze względu na sposób podziału tekstu i formatowania żądania.

Najwyższy priorytet ma okno ustawione ręcznie w zaawansowanych ustawieniach danej rozmowy. Jeśli go nie ustawisz, Agora użyje wartości zapisanej w edytorze modelu. Wyczyść pole w edytorze, aby przywrócić automatyczne rozpoznawanie. Jeśli Agora nie rozpozna zdalnego modelu, zastosuje bieżące ustawienie globalne. Modele lokalne korzystają z własnego ustawienia rozmiaru kontekstu.

## Wizualizacja przesuwania okna { #visualize-context-roll-out }

Włącz **Wizualizuj przesuwanie okna kontekstu**, aby przyciemnić wiadomości, które nie mieszczą się w bieżącym żądaniu. Pozostaną w rozmowie. Po zmianie gałęzi lub zwiększeniu limitu model może znów je otrzymać.

## Kompaktowanie kontekstu { #context-compact }

Kompaktowanie zapisuje podsumowanie starszej części rozmowy w osobnej kapsułce. Ostatnie wiadomości mogą pozostać w kontekście w pełnym brzmieniu. Wszystkie oryginalne wiadomości zostają w historii.

- **Automatyczne kompaktowanie** rozpoczyna się, gdy szacowane wykorzystanie okna osiągnie ustawiony próg. Domyślnie wynosi on 90%.
- **Model kompaktowania** pozwala wybrać jeden z włączonych modeli do tworzenia podsumowań. Jeśli opcja **Zachowaj kontekst** jest włączona, Agora używa modelu rozmowy.
- **Ostatnie wiadomości do zachowania** określają, ile ostatnich wiadomości od 0 do 20 ma pozostać w pełnym brzmieniu po podsumowaniu.
- **Prompt kompaktowania** zawiera instrukcje tworzenia podsumowania.

Możesz też dotknąć wskaźnika na dolnym pasku rozmowy i wybrać **Kompaktuj kontekst**. Podczas ręcznego kompaktowania przyciski działają tak jak podczas generowania odpowiedzi. Gdy pole wiadomości jest puste, widzisz **Zatrzymaj**. Tekst i załączniki możesz wysłać do kolejki. Agora przetworzy je po zakończeniu kompaktowania.

## Kapsułki z podsumowaniem { #compact-capsules }

Dotknij kapsułki, aby przeczytać podsumowanie. Menu z dodatkowymi opcjami pozwala ponownie utworzyć podsumowanie lub je usunąć.

Po usunięciu kapsułki znika tylko wyznaczona przez nią granica. Sąsiednie części gałęzi znów się łączą, a oryginalne wiadomości pozostają na miejscu.

!!! tip "Wskazówka"
    Aby zmniejszyć rozmiar żądania, obniż limit tokenów. Jeśli w długiej rozmowie chcesz zachować istotne informacje bez wysyłania wszystkich wcześniejszych wiadomości w całości, skorzystaj z kompaktowania.

!!! note "Pamiętaj"
    Podsumowanie tworzy model. Zanim oprzesz na nim dalszą pracę, sprawdź najważniejsze fakty.
