"""Check the two Agora catalogs and shared WebUI. Python 3.10+, no dependencies."""
import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

LANGS = "en zh zh-Hant es fr de ru pt-BR ja ko ar vi pl".split()
QUALIFIERS = {"en": "", "zh-Hant": "-zh-rTW", "pt-BR": "-pt-rBR"}
QUANTITIES = {"zero", "one", "two", "few", "many", "other"}
SLOTS = re.compile(r"%(?:\d+\$)?[-+#0 ,(]*\d*(?:\.\d+)?[sdif]|\{\{?\w+(?::[^{}]+)?\}?\}")
issues = []
review = []


def require(condition, label):
    if not condition:
        issues.append(label)


def read(path):
    return path.read_text(encoding="utf-8-sig")


def quantities(lang):
    if lang in ("zh", "zh-Hant", "ja", "ko", "vi"):
        return {"other"}
    if lang in ("pl", "ru"):
        return {"one", "few", "many", "other"}
    return QUANTITIES if lang == "ar" else {"one", "other"}


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate key {key}")
        result[key] = value
    return result


def catalog(path):
    text = read(path).strip()
    if path.suffix == ".js":
        text = text.removeprefix("export default ").removesuffix(";")
    try:
        return json.loads(text, object_pairs_hook=unique)
    except ValueError as error:
        sys.exit(f"{path}: {error}")


def keys(label, actual, expected):
    for key in sorted(set(expected) - set(actual)):
        issues.append(f"{label} missing {key}")
    for key in sorted(set(actual) - set(expected)):
        issues.append(f"{label} unexpected {key}")


def android(directory, lang):
    result = {}
    seen = set()
    for path in sorted(directory.glob("*.xml")):
        for item in ET.parse(path).getroot():
            if item.tag not in ("string", "plurals", "string-array"):
                continue
            key = item.tag + "/" + item.attrib["name"]
            require(key not in seen, f"{path} duplicate {key}")
            seen.add(key)
            if item.get("translatable") == "false":
                continue
            if item.tag == "string":
                result[key] = "".join(item.itertext())
            elif item.tag == "string-array":
                for index, child in enumerate(item):
                    result[f"{key}/{index}"] = "".join(child.itertext())
            else:
                forms = unique((child.attrib["quantity"], "".join(child.itertext())) for child in item)
                keys(key + " " + lang, forms, quantities(lang))
                for form, value in forms.items():
                    result[key + "." + form] = value
    require(result, f"No strings under {directory}")
    return result


def english_titles(runtime, strings, tools, labels, browser, operations):
    # Audit the rendered title registry, not every tool_* key (many are summaries).
    source = read(runtime / "ToolPresentation/ToolLabels.cs")
    body = source.partition("public static string Title(")[2].partition("return key")[0]
    titles = set(re.findall(r'"(tool_[a-z_]+)"', body))
    require(len(titles) >= 45, "Check ToolLabels.Title registry coverage")
    titles.update(k for k in tools if k.startswith("phone_") and
                  not k.startswith(("phone_done_", "phone_running_", "phone_claim_denied")))
    titles.update(("code_execution", "deepseek_search", "google_search", "openai_search"))
    titles.update("remote_card_" + k for k in (operations | {"call", "search"}))
    def check_title(key, value):
        words = value.split()
        minor = "a an the and but for nor or so yet as at by from in of on per to via with".split()
        require(bool(words) and all(w[0].isupper() or (0 < i < len(words)-1 and w in minor)
                                    for i, w in enumerate(words)), "English Title Case " + key + " " + value)
    for key in sorted(titles):
        check_title(key, tools.get(key, ""))
        require(strings.get("string/" + key) == tools.get(key), "English tool title mismatch " + key)
    for key in ("models_show_provider_name", "remote_tools_enable", "remote_tools_access",
                "remote_tools_permissions", "remote_tools_read", "remote_tools_send", "remote_tools_stop",
                "remote_tools_ask", "remote_tools_grant", "remote_tools_search", "remote_tools_call"):
        check_title(key, strings.get("string/" + key, ""))
    for key in ("Show Provider Name", "Sign In", "Sign Out", "Account Info", "Microphone Input", "System Default"):
        require(key in labels, "Missing English settings title " + key)
    for key in ("compactTitle", "forkFromHere", "deleteCompactTitle", "replaceAll", "messageDetails"):
        check_title(key, browser.get(key, ""))
    for op in operations | {"search", "call"}:
        active = tools.get("remote_card_active_" + op, "")
        require(active.endswith("…") and " · " not in active, "Use an active summary for " + op)
    require(tools.get("remote_card_read_messages") == "Read Remote Messages" and
            tools.get("remote_card_done_read_messages") == "Read remote messages",
            "Use distinct title and summary case for Remote")


def flatten(data, prefix=""):
    for key, value in data.items():
        if isinstance(value, dict):
            if "other" in value and set(value) <= QUANTITIES:
                for form, text in value.items():
                    yield prefix + key + "." + form, text
            else:
                yield from flatten(value, prefix + key + "/")
        else:
            yield prefix + key, value


def check(label, lang, data, base, plural=False):
    expected = {}
    for key, value in base.items():
        name, _, form = key.rpartition(".")
        if plural and form in QUANTITIES:
            if form == "other":
                for quantity in quantities(lang):
                    expected[name + "." + quantity] = base.get(name + "." + quantity, value)
        else:
            expected[key] = value
    keys(f"{label} {lang}", data, expected)
    for key in data.keys() & expected.keys():
        value = data[key]
        where = f"{label} {lang} {key}"
        if not isinstance(value, str) or not value.strip():
            issues.append(where + " blank or non-string")
            continue
        original = expected[key]
        require(sorted(SLOTS.findall(value)) == sorted(SLOTS.findall(original)), where + " format mismatch")
        if lang in ("zh", "zh-Hant"):
            require(not re.search(r"\b(provider|account)s?\b", value, re.I), where + " untranslated terminology")
        if lang != "en" and value == original and re.search("[a-zA-Z]", value):
            # Brands, shared terms and units can be identical. Flag copied English sentences.
            words = re.findall(r"\b[a-zA-Z]{2,}\b", value)
            require(len(words) < 4 or "://" in value, where + " possible English fallback")
            review.append(where + " = " + value)


def source_check(app, desktop, web, ui, browser):
    groups = read(app / "java/com/newoether/agora/tool/SessionToolGroup.kt")
    ids = re.findall(r'^    [A-Z_]+\("([a-z_]+)"', groups, re.M)
    keys("Browser tool groups", [k.split("/")[1] for k in browser if k.startswith("sessionToolsGroups/")], ids)
    roots = {k.split("/")[0].split(".")[0] for k in browser}
    for path in web.glob("*.js"):
        for key in re.findall(r"(?<![\w.])t\.(\w+)", read(path)):
            require(key in roots, f"{path.name} missing browser label {key}")
    # Static literals only. Review interpolations, aliases and message assembly in the diff.
    for path in desktop.rglob("*.cs"):
        if {"bin", "obj"} & set(path.parts):
            continue
        source = read(path)
        functions = r"UiText\.(?:Get|Format)|DesktopSettingsPage\.Group"
        if "using static AgoraDesktop.UiText;" in source:
            functions += r"|(?<!\.)(?:Get|Format)"
        for match in re.finditer(r'\b(?:' + functions + r')\(\s*("(?:\\.|[^"\\])*")\s*[,)]', source):
            key = json.loads(match[1])
            require(key in ui, f"{path.name} missing UI key {key}")
    for root, pattern, regex in [
        (app / "java", "*.kt", r'\b(?:Text\(\s*(?:text\s*=\s*)?|contentDescription\s*=\s*)"([^"$\n]+)"'),
        (desktop, "*.cs", r'\b(?:Text|Content|ToolTip|Watermark)\s*=\s*"([^"\n]+)"'),
        (web, "*.js", r'\b(?:aria-label|placeholder|title)="([^"]+)"'),
    ]:
        for path in root.rglob(pattern):
            if {"bin", "obj", "vendor", "i18n"} & set(path.parts):
                continue
            for match in re.finditer(regex, read(path)):
                if re.search(r"[A-Za-z]{3}|[\u4e00-\u9fff]", match[1]):
                    text = match[1]
                    if text.startswith("${") and text.endswith("}"):
                        continue
                    # Supported document type, project URL and the sponsor's own bilingual name.
                    require(text in {"PDF", "agora.newoether.com", "Afdian (爱发电)"}, f"{path.name} inline {text}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--peer-root", type=Path)
    parser.add_argument("--review", action="store_true", help="List same-as-English and possible inline text for review")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    if (root / "app/src/main").exists():
        mobile, desktop = root, args.peer_root or root.parent / "AgoraDesktop"
    else:
        mobile, desktop = args.peer_root or root.parent / "Agora", root
    app = mobile / "app/src/main"
    runtime = desktop / "Agora.Execution"
    ui_root = desktop / "AgoraDesktop"
    web, other = app / "assets/webui", runtime / "WebUi/Assets"
    for path in (mobile, desktop):
        require(read(path / "development/verify-i18n.py") == read(Path(__file__)), "Different verification scripts")
    for directory, ext in [(web / "i18n", "js"), (runtime / "ToolPresentation/Strings", "json")]:
        keys(str(directory), [p.stem for p in directory.glob("*." + ext)], LANGS)
    folders = {lang: "values" + QUALIFIERS.get(lang, "-" + lang) for lang in LANGS}
    keys("Android", [p.name for p in (app / "res").glob("values*")
                     if re.fullmatch(r"values(?:-[a-z]{2,3}(?:-r[A-Z]{2})?)?", p.name)], folders.values())
    ui = catalog(ui_root / "Assets/strings.json")
    for key, row in ui.items():
        keys(key, row, LANGS[1:])
    router = catalog(app / "resources/agora/remote/remote.v1.json")
    operations = {item["name"] for item in router["actions"]}
    error_fields = router["error_schema"]["properties"]["error"]["properties"]
    reasons = set(error_fields["code"]["enum"]) | (set(error_fields["next"]["enum"]) - {"none"})
    remote_keys = {"remote_card_" + stage + op for op in operations for stage in ("", "active_", "failed_", "stopped_")}
    remote_keys.update("remote_card_error_" + code for code in reasons)
    base = {}
    for lang in LANGS:
        strings = android(app / "res" / folders[lang], lang)
        tools = catalog(runtime / f"ToolPresentation/Strings/{lang}.json")
        browser = unique(flatten(catalog(web / f"i18n/{lang}.js")))
        labels = {key: key if lang == "en" else row.get(lang) for key, row in ui.items()}
        if lang == "en":
            english_titles(runtime, strings, tools, labels, browser, operations)
        for name, data in [("Android", strings), ("Desktop", labels), ("Tools", tools), ("WebUI", browser)]:
            check(name, lang, data, base.setdefault(name, data), name != "Desktop")
        for key in ("provider_account_name", *(k for k in base["Tools"] if k.startswith("provider_login_"))):
            require(strings.get("string/" + key) == tools.get(key) and key in tools, f"{lang} inconsistent {key}")
        remote = {key.split("/", 1)[1]: text.replace("\\'", "'") for key, text in strings.items()
                  if key.startswith(("string/remote_card_", "plurals/remote_card_"))}
        desktop_remote = {key: text for key, text in tools.items() if key.startswith("remote_card_")}
        require(remote == desktop_remote, lang + " mismatched remote operation labels")
        for op in operations | {"search", "call"}:
            active = tools.get("remote_card_active_" + op, "")
            require(active.endswith("…") and "·" not in active and "•" not in active,
                    lang + " needs a direct progress summary for " + op)
        for key in remote_keys - remote.keys():
            issues.append(lang + " missing " + key)
        title = strings.get("string/models_show_provider_name")
        account = tools.get("provider_account_name", "").replace("%1$s", "ChatGPT")
        if lang == "zh":
            require(title == labels.get("Show Provider Name") == "显示提供商名称", "Chinese provider toggle")
            require(account == "ChatGPT 账号", "Chinese account label")
        if lang == "zh-Hant":
            require(title == "顯示服務商名稱" and account == "ChatGPT 帳號", "Traditional Chinese model labels")
        if lang != "en":
            require(title and title == labels.get("Show Provider Name") and account != "ChatGPT Account" and "Show Provider Name" not in (title, labels.get("Show Provider Name")),
                    lang + " English account or toggle")
    def files(folder):
        return {p.relative_to(folder) for p in folder.rglob("*") if p.is_file() and p.relative_to(folder) != Path("LICENSE")}

    keys("Browser assets", files(web), files(other))
    for path in files(web) & files(other):
        def content(folder):
            raw = (folder / path).read_bytes()
            return raw.replace(b"\r\n", b"\n") if path.suffix in {".css", ".js", ".mjs", ".html", ".svg", ".LICENSE"} else raw
        require(content(web) == content(other), f"WebUI mismatch {path}")
    source_check(app, ui_root, web, ui, base["WebUI"])
    print(f"{len(operations)} remote operations and {len(error_fields['code']['enum'])} error codes.")
    print(f"{len(LANGS)} languages. English entries including plural forms:", {k: len(v) for k, v in base.items()})
    print(f"{len(review)} potential exceptions (--review), {len(issues)} errors.")
    if args.review:
        sys.stdout.reconfigure(encoding="utf-8")
        print("\n".join(sorted(review)))
    if issues:
        sys.exit("\n".join(sorted(issues)))


if __name__ == "__main__":
    main()
