# Prompty systemowe { #system-prompts }

Otwórz **Ustawienia → Prompty systemowe**, aby zarządzać zestawami instrukcji do wielokrotnego użytku.

## Tworzenie i edycja { #create-and-edit }

Przy tworzeniu promptu wybierz szablon **Pusty** lub **Domyślny**. Edytor zawiera trzy uporządkowane części.

- **System** określa całą wiadomość systemową widoczną dla dostawcy.
- **Użytkownik** określa format zwykłych wiadomości użytkownika.
- **Asystent** określa format zwykłych odpowiedzi asystenta.

Wybierz **Dodaj zmienną**, aby wstawić zaokrągloną etykietę w miejscu kursora. Tryb **Zwykły tekst** pokazuje ten sam szablon z podwójnymi nawiasami klamrowymi. Etykiety **Wiadomość użytkownika** i **Odpowiedź asystenta** wskazują miejsce na oryginalny tekst. Aby zapisać szablony użytkownika i asystenta, w każdym z nich umieść dokładnie jedno wystąpienie `{{prompt}}`.

Kopiowanie lub wycinanie etykiety umieszcza w schowku jej zapis źródłowy, np. `{{date}}`. Podczas wklejania edytor graficzny zamienia rozpoznane zmienne na etykiety. W trybie zwykłego tekstu widać nawiasy. Aby wyświetlić nazwę zmiennej dosłownie, wklej `\{{date}}`.

Zmienna `{{memory_catalog}}` wyświetla nazwy i opisy wpisów pamięci, gdy włączony jest dostęp do zapisanej pamięci i narzędzia pamięci.

Dostępne zmienne kontekstu to `{{time}}`, `{{date}}`, `{{sent_time}}`, `{{sent_date}}`, `{{active_memory}}`, `{{skill_catalog}}`, `{{current_model_id}}` oraz `{{message_model_id}}`. Zmienna `{{current_model_id}}` wskazuje model wybrany do wysyłanego żądania. Agora ustala `{{message_model_id}}` osobno dla każdej zwykłej wiadomości w historii na podstawie modelu, który ją utworzył. Jeśli wiadomość nie ma informacji o modelu, wartość jest pusta. W starszych szablonach `{{model_id}}` działa jako alias `{{current_model_id}}`. Przy tworzeniu nowych szablonów ten alias nie pojawia się na liście.

Dawne zmienne z instrukcjami obsługi narzędzi zniknęły z listy. W zmodyfikowanym szablonie taka zmienna jest widoczna jako nieznany element, który można usunąć. Nie dodaje tekstu do podglądu ani do żądania. Samo otwarcie edytora nie zmienia zapisanego szablonu.

Agora ustala wartości zmiennych bezpośrednio przed wysłaniem każdego żądania do dostawcy, także przy kontynuacji po użyciu narzędzia i ponawianiu transmisji. Wyjątkiem są `{{active_memory}}` i `{{skill_catalog}}`. Ich wartości są pobierane raz na początku odpowiedzi i pozostają stałe we wszystkich jej żądaniach, co ułatwia ponowne wykorzystanie pamięci podręcznej promptów. Zmiany dokonane w trakcie odpowiedzi będą widoczne przy następnej. Aktualną pamięć aktywną można odczytać narzędziem `active_memory_read`. Podgląd w edytorze używa przykładowych wartości, które nie są zapisywane na potrzeby przyszłych żądań.

W zwykłej rozmowie wybrany szablon systemowy określa całą treść promptu systemowego. Agora nie dopisuje ukrytych instrukcji o pamięci, umiejętnościach, środowisku wykonawczym ani narzędziach.

Szablon domyślny zaczyna się od jednego edytowalnego bloku tekstu. Obejmuje on odpowiedzi, narzędzia, pamięć, umiejętności, wcześniejsze rozmowy, sieć, urządzenia, podagentów i automatyzację oraz pytania do użytkownika. Te części pozostają w szablonie niezależnie od włączonych narzędzi. Dalej znajdują się katalog pamięci i katalog umiejętności, a na końcu aktywna pamięć. O dostępności narzędzi decydują uprawnienia. Usunięcie zmiennej usuwa jej treść z promptu.

Szablony użytkownika i asystenta dotyczą tylko zwykłych wiadomości. Komunikaty narzędzi, kompaktowanie kontekstu, generowanie tytułów i pozostałe specjalne operacje korzystają z własnych formatów. Zmiany trzeba zapisać. Jeśli spróbujesz wyjść z edytora z niezapisanymi zmianami, Agora zapyta, czy odrzucić szkic.

## Zarządzanie i wybór { #manage-and-select }

Prompty możesz edytować, powielać, usuwać i oznaczać jako domyślne dla całej aplikacji. W konkretnej rozmowie możesz zachować domyślny prompt lub wybrać inny zapisany zestaw.

Agora aktualizuje automatycznie tylko dokładne, niezmodyfikowane kopie znanych starszych szablonów wbudowanych. Zachowuje własny tekst systemowy użytkownika i formaty wiadomości. Wbudowany szablon domyślny może zmieniać się wraz z funkcjami aplikacji.
