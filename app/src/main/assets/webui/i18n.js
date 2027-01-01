import en from "./i18n/en.js";
import zh from "./i18n/zh.js";
import zhHant from "./i18n/zh-Hant.js";
import es from "./i18n/es.js";
import fr from "./i18n/fr.js";
import de from "./i18n/de.js";
import ru from "./i18n/ru.js";
import ptBR from "./i18n/pt-BR.js";
import ja from "./i18n/ja.js";
import ko from "./i18n/ko.js";
import ar from "./i18n/ar.js";
import vi from "./i18n/vi.js";
import pl from "./i18n/pl.js";

const TEXT = { en, zh, "zh-Hant": zhHant, es, fr, de, ru, "pt-BR": ptBR, ja, ko, ar, vi, pl };

// Resolve the browser separately from host-generated cards. Never evaluate translated text as code.
function browserLocale(tag) {
  const parts = (tag || "").toLowerCase().split("-");
  if (parts[0] === "zh") {
    if (parts[1] === "hans") return "zh";
    return ["hant", "tw", "hk", "mo"].includes(parts[1]) ? "zh-Hant" : "zh";
  }
  if (parts[0] === "pt") return "pt-BR";
  return Object.hasOwn(TEXT, parts[0]) ? parts[0] : "en";
}

function browserStrings(source, plurals) {
  const result = {};
  for (const [key, text] of Object.entries(source)) {
    const counted = typeof text === "object" && Object.hasOwn(text, "other");
    if (!counted && typeof text === "object") result[key] = browserStrings(text, plurals);
    else if (counted || /%\d+\$s/.test(text)) {
      result[key] = (...args) => {
        if (key === "locked") args[0] = Math.ceil(args[0] / 60);
        const format = counted ? text[plurals.select(args[0])] ?? text.other : text;
        return format.replace(/%(\d+)\$s/g, (_, index) => args[Number(index) - 1]);
      };
    } else result[key] = text;
  }
  return result;
}

export const t = {};
function updateBrowserLanguage() {
  const locale = browserLocale(navigator.language);
  Object.assign(t, browserStrings(TEXT[locale], new Intl.PluralRules(locale)));
  document.documentElement.lang = locale;
  document.documentElement.dir = locale === "ar" ? "rtl" : "ltr";
}
updateBrowserLanguage();
globalThis.addEventListener?.("languagechange", updateBrowserLanguage);
