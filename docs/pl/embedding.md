# Wektoryzacja i RAG { #embedding-rag }

Modele osadzania zamieniają tekst rozmów w wektory wykorzystywane przy wyszukiwaniu według znaczenia. Skonfigurujesz je w sekcji **Ustawienia → Wyszukiwanie rozmów**.

## Dostawcy i gotowe ustawienia { #providers-and-presets }

Dostępne są między innymi następujące konfiguracje.

- OpenAI — `text-embedding-3-small`, `text-embedding-3-large`, `text-embedding-ada-002`
- Mistral — `mistral-embed`
- Voyage AI — `voyage-3-large`, `voyage-3-lite`, `voyage-code-3`
- SiliconFlow — `BAAI/bge-m3`, `BAAI/bge-large-en-v1.5`
- OpenRouter — modele osadzania OpenAI dostępne za pośrednictwem OpenRouter
- Ollama, lokalny model osadzania lub własny serwer

Zdalna wektoryzacja korzysta z danych dostępowych i bazowego adresu URL wybranego dostawcy. Tekst opuszcza urządzenie i trafia do tej usługi. Przy lokalnej wektoryzacji tekst pozostaje na urządzeniu.

## Ustawienia RAG { #rag-controls }

- Zakres kontekstu od 4 do 32 kroków rozmowy, co 4 kroki.
- Liczba wyników od 5 do 30, co 5 wyników.
- Próg podobieństwa od 0 do 1, domyślnie 0,5.

Po zmianie modelu może być konieczne ponowne utworzenie wektorów dla zindeksowanych treści. Do tego czasu wyniki mogą być niepełne. Zobacz [Wyszukiwanie rozmów](search.md) oraz [Prywatność i bezpieczeństwo](privacy.md).
