import { browserStringsSource } from "./browser-strings.mjs";
import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import vm from "node:vm";
import { h } from "../../main/assets/webui/vendor/preact.mjs";
import htm from "../../main/assets/webui/vendor/htm.mjs";

const read = name => fs.readFileSync(new URL(`../../main/assets/webui/${name}`, import.meta.url), "utf8");
const prepare = source => source.replace(/^import .*;\r?\n/gm, "").replace(/export /g, "");
function strings(language) {
  const context = vm.createContext({ navigator: { language }, document: { documentElement: {} } });
  vm.runInContext(prepare(browserStringsSource()) + "\nglobalThis.result = t;", context);
  return { t: context.result, lang: context.document.documentElement.lang };
}

test("browser Todo and Subagent labels keep complete en and zh statuses", () => {
  for (const [language, expectedLang] of [["en-US", "en"], ["zh-CN", "zh"], ["en-GB", "en"], ["xx", "en"]]) {
    const { t, lang } = strings(language);
    assert.equal(lang, expectedLang);
    assert.deepEqual(Object.keys(t.todoStatuses).sort(), ["completed", "in_progress", "pending"]);
    assert.deepEqual(Object.keys(t.subagentStatuses).sort(), ["completed", "failed", "idle", "running", "stopped"]);
    for (const label of [t.todoTitle, t.sourceSubagent, t.backToParent, ...Object.values(t.todoStatuses), ...Object.values(t.subagentStatuses)]) {
      assert.equal(typeof label, "string");
      assert.ok(label.length);
      if (lang === "zh") assert.match(label, /[\u3400-\u9fff]/);
    }
    assert.equal(t.todoProgress(1, 3), "1 / 3");
    assert.equal(t.subagentsCount(3), lang === "zh" ? "3 个子代理" : "3 Subagents");
    assert.equal(t.subagentsRunningCount(1), lang === "zh" ? "1 个运行中" : "1 Running");
    assert.equal(t.subagentsRunningCount(2), lang === "zh" ? "2 个运行中" : "2 Running");
  }
  assert.equal(strings("zh").t.sourceSubagent, "子代理");
});

test("tool card icons consume projected kinds without translating protocol identifiers", () => {
  const context = vm.createContext({
    html: htm.bind(h), icon: (path, viewBox) => ({ path, viewBox }),
    ICON_BUILD: "tool", ICON_CHECKLIST: "todo", ICON_ACCOUNT_TREE: "subagent",
    ICON_IMAGE: "image", ICON_MOBILE_HAND: "phone", ICON_NEUROLOGY: "thinking",
  });
  vm.runInContext(prepare(read("detail-sheet.js")), context);
  for (const kind of ["TODO_READ", "TODO_UPDATE"]) {
    assert.equal(context.CardIcon({ kind: "TOOL", toolKind: kind }).path, "todo");
  }
  for (const kind of ["SUBAGENT_SPAWN", "SUBAGENT_SEND", "SUBAGENT_WAIT", "SUBAGENT_LIST", "SUBAGENT_STOP"]) {
    assert.equal(context.CardIcon({ kind: "TOOL", toolKind: kind }).path, "subagent");
  }
  assert.equal(context.CardIcon({ kind: "TOOL", toolKind: "PHONE" }).path, "phone");
  assert.equal(context.CardIcon({ kind: "TOOL", toolKind: "PHONE" }).viewBox, "0 0 24 24");
  for (const kind of [undefined, "UNKNOWN", "MCP", "FILE_READ"]) {
    assert.equal(context.CardIcon({ kind: "TOOL", toolKind: kind }).path, "tool");
  }
  assert.equal(context.CardIcon({ kind: "THINKING" }).viewBox, "0 0 960 960");
});

test("browser language changes refresh the existing translation object and document direction", () => {
  let update;
  const context = vm.createContext({
    navigator: { language: "en-US" }, document: { documentElement: {} },
    addEventListener: (event, handler) => { if (event === "languagechange") update = handler; },
  });
  vm.runInContext(prepare(browserStringsSource()) + "\nglobalThis.result = t;", context);
  const t = context.result;
  const root = context.document.documentElement;
  for (const [language, locale] of Object.entries({
    "zh-CN": "zh", "zh-TW": "zh-Hant", "zh-Hant-HK": "zh-Hant", "zh-Hans-HK": "zh",
    "es-MX": "es", "fr-FR": "fr", "de-DE": "de", "ru-RU": "ru", "pt-BR": "pt-BR",
    "ja-JP": "ja", "ko-KR": "ko", "ar-SA": "ar", "vi-VN": "vi", "pl-PL": "pl", xx: "en",
  })) {
    context.navigator.language = language;
    update();
    assert.equal(root.lang, locale);
    assert.equal(root.dir, locale === "ar" ? "rtl" : "ltr");
    assert.ok(t.todoStatuses.pending && t.subagentStatuses.running);
    assert.ok(t.sessionToolsGroups.remote);
    if (locale === "zh") assert.equal(t.sessionToolsGroups.remote, "远程");
    assert.match(t.locked(61), /2/);
    assert.ok(t.globalDefault("my $& %1$s").includes("my $& %1$s"));
    if (locale === "zh-Hant") assert.equal(t.messageDetails, "訊息詳情");
    if (locale === "ja") assert.equal(t.messageDetails, "メッセージの詳細");
    if (locale === "en") assert.equal(t.messageDetails, "Message Details");
    else assert.notEqual(t.messageDetails, "Message Details");
  }
});

test("counted browser messages select the locale's plural forms", () => {
  const { t } = strings("en");
  assert.equal(t.subagentsCount(1), "1 Subagent");
  assert.equal(t.sendPages(1), "Send 1 page");
  assert.equal(t.sendPages(2), "Send 2 pages");
  assert.equal(t.tokenCountWithCached(1, 0), "1 token (0 cached)");
  assert.equal(strings("ru").t.subagentsCount(22), "22 субагента");
  assert.equal(strings("ru").t.extractFrames(21), "Извлечь 21 кадр");
  assert.equal(strings("pl").t.tokens(5), "5 tokenów");
  assert.equal(strings("ar").t.subagentsCount(3), "3 وكلاء فرعيين");
});
