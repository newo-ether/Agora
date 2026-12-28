# Transkrypcja obrazów { #image-transcription }

Otwórz **Ustawienia → Transkrypcja obrazów**, aby skonfigurować automatyczne opisywanie obrazów lub odczytywanie z nich tekstu dla modeli, które tego potrzebują.

## Dostępne ustawienia { #controls }

- Włącz lub wyłącz transkrypcję obrazów.
- Wybierz model do transkrypcji.
- Zmień prompt transkrypcji.
- Wskaż modele rozmowy, które mają korzystać z transkrypcji.
- Ustaw liczbę obrazów w partii od 1 do 10. Domyślna wartość to 3.

Model transkrypcji korzysta z klucza API i bazowego adresu URL swojego dostawcy. Gdy rozpocznie się transkrypcja, ten dostawca otrzyma obrazy i prompt. Początkowo lista docelowych modeli rozmowy jest pusta, nawet gdy główny przełącznik funkcji jest włączony.

Czas oczekiwania i niezawodność zależą od ograniczeń dostawcy, rozmiaru obrazów i wielkości partii. Mniejsza partia nie gwarantuje większej dokładności.

Zobacz [Modele](models.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
