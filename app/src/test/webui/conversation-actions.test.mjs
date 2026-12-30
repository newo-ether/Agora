import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import vm from "node:vm";

function fixture() {
  const sent = [];
  const context = vm.createContext({
    location: { protocol: "http:", host: "localhost" },
    sessionSignedIn: async () => true,
    performance: { now: () => 0 }, t: {},
    setTimeout: () => 0, clearTimeout() {},
    WebSocket: class { static OPEN = 1; },
  });
  const source = ["conversation-commands.js", "sync.js"].map(file =>
    fs.readFileSync(new URL(`../../main/assets/webui/${file}`, import.meta.url), "utf8")).join("\n");
  vm.runInContext(source.replace(/^import .*;\r?\n/gm, "").replace(/export /g, ""), context);
  context.transport = { readyState: 1, send: text => sent.push(JSON.parse(text)) };
  vm.runInContext('socket = transport; update({ connected: true, openId: "running", openStatus: "ready", conversations: [{ id: "running", generating: true }], generating: true })', context);
  vm.runInContext(`function confirmedDelete(conversationId) {
    update({ deletePreview: { conversationId, connectionId: state.connectionId, seq: openSeq, requestId: "proof" } });
    return sync.deleteConversation(conversationId, state.deletePreview);
  }`, context);
  return { sent, evaluate: code => vm.runInContext(code, context) };
}

test("a delete needs its current socket, sequence, target and one-use server preview", () => {
  const f = fixture();
  assert.equal(f.evaluate('sync.deleteConversation("b")'), null);
  f.evaluate('update({ connectionId: "here" }); sync.previewDelete("b")');
  const offer = { ...f.sent[0], requestId: "ticket", device: "Desktop · Android · test" };
  assert.equal(offer.type, "conversation_delete_preview");
  f.evaluate(`receive(${JSON.stringify({ ...offer, connectionId: "elsewhere" })}, 0)`);
  assert.equal(f.evaluate('sync.deleteConversation("b", state.deletePreview)'), null);
  f.evaluate(`receive(${JSON.stringify(offer)}, 0); const preview = state.deletePreview;`);
  assert.equal(f.evaluate('preview.device'), offer.device);
  assert.equal(f.evaluate('sync.deleteConversation("a", preview)'), null);
  assert.equal(f.evaluate('openSeq++; sync.deleteConversation("b", preview)'), null);
  assert.equal(f.evaluate('openSeq--; sync.deleteConversation("b", preview).requestId'), offer.requestId);
  assert.equal(f.evaluate('state.deletePreview'), null);
  assert.equal(f.sent.length, 2);
});

test("running conversations route pin, title, rename and delete without a generation guard", () => {
  const f = fixture();
  f.evaluate('sync.pin("running", true); sync.generateTitle("running"); sync.renameConversation("running", "Named"); confirmedDelete("background")');
  assert.deepEqual(f.sent.map(command => command.type), ["pin", "conversation_title", "conversation_rename", "conversation_delete"]);
  assert.equal(f.sent[1].conversationId, "running");
});

test("title routing still refuses loading and disconnected requests", () => {
  const f = fixture();
  assert.equal(f.evaluate('update({ openStatus: "loading" }); sync.generateTitle("running")'), false);
  assert.equal(f.evaluate('update({ openStatus: "ready", connected: false }); sync.generateTitle("running")'), false);
  assert.equal(f.sent.length, 0);
});

test("running selected delete keeps confirmation covering and rejects duplicate commands", () => {
  const f = fixture();
  f.evaluate('confirmedDelete("running")');
  assert.equal(f.sent.length, 0);
  assert.equal(f.evaluate('state.switching.phase'), "covering");
  assert.equal(f.evaluate('state.switching.confirmation'), true);
  assert.equal(f.evaluate('sync.deleteConversation("running")'), null);
  f.evaluate('sync.covered(state.switching.id)');
  assert.equal(f.sent.length, 1);
  assert.equal(f.sent[0].type, "conversation_delete");
});

function childFixture() {
  const f = fixture();
  f.evaluate(`openSeq = 7; update({ connectionId: "session", openId: "child", openStatus: "ready",
    parentConversationId: "parent", subagents: [{ id: "child", title: "Child" }],
    composer: { conversationId: "child", seq: 7, phase: "IDLE", attachments: [], queue: [] } });
    confirmedDelete("child"); sync.covered(state.switching.id);`);
  const command = f.sent[0];
  assert.equal(command.type, "conversation_delete");
  assert.equal(command.conversationId, "child");
  assert.equal(f.evaluate("state.switching.phase"), "loading");
  return { ...f, command,
    receive(event) { f.evaluate(`receive(${JSON.stringify(event)}, 0)`); },
  };
}
const parentPath = { type: "path", conversationId: "parent", seq: 7, generating: false,
  messages: [{ id: "parent-message", parentId: null }] };
const parentComposer = { type: "composer", conversationId: "parent", seq: 7,
  phase: "IDLE", actionId: 0, editRevision: 0, text: "", generating: false };

test("child conversation deletion retains confirmation across opened parent until exact receipt and exit", () => {
  for (const receiptFirst of [false, true]) {
    const f = childFixture(), id = f.command.actionId;
    const success = { type: "conversation_delete", conversationId: "child", actionId: id, success: true };
    if (receiptFirst) f.receive(success);
    assert.equal(f.evaluate("state.switching.confirmation"), true);
    assert.equal(f.evaluate("state.switching.phase"), "loading");
    f.receive({ type: "opened", conversationId: "parent", seq: 7 });
    assert.equal(f.evaluate("state.openId"), "parent");
    assert.equal(f.evaluate("state.openStatus"), "loading");
    assert.equal(f.evaluate("state.switching.id"), id);
    assert.equal(f.evaluate("state.switching.command.conversationId"), "child");
    assert.equal(f.evaluate("state.switching.confirmation"), true);
    assert.equal(f.evaluate("state.switching.phase"), "loading");
    if (!receiptFirst) {
      f.receive({ ...success, conversationId: "parent" });
      f.receive({ ...success, actionId: id + 99 });
      assert.equal(f.evaluate("state.conversationDelete.actionId"), id);
      assert.equal(f.evaluate("state.conversationDeleteResult"), null);
    }
    f.receive(parentPath);
    f.receive(parentComposer);
    assert.equal(f.evaluate("state.openId"), "parent");
    assert.equal(f.evaluate("state.openStatus"), "ready");
    assert.equal(f.evaluate("state.path[0].id"), "parent-message");
    assert.equal(f.evaluate("state.composer.conversationId"), "parent");
    assert.equal(f.evaluate("state.switching.confirmation"), true);
    if (!receiptFirst) {
      assert.equal(f.evaluate("state.switching.phase"), "loading");
      f.receive(success);
    }
    assert.equal(f.evaluate("state.switching.phase"), "loading");
    f.receive({ type: "todo", conversationId: "parent", seq: 7, items: [] });
    f.receive({ type: "subagents", conversationId: "parent", seq: 7, parentConversationId: null, items: [] });
    assert.equal(f.evaluate("state.switching.phase"), "loading");
    f.receive({ type: "interactions", conversationId: "parent", seq: 7, items: [], actionId: 0 });
    assert.equal(f.evaluate("state.switching.phase"), "settling");
    assert.equal(f.evaluate("state.conversationDelete"), null);
    assert.equal(f.evaluate("state.conversationDeleteResult.actionId"), id);
    assert.equal(f.evaluate("state.switching.confirmation"), true);
    f.evaluate(`sync.confirmationExited(${id + 99})`);
    assert.equal(f.evaluate("state.switching.confirmation"), true);
    f.evaluate(`sync.confirmationExited(${id})`);
    assert.equal(f.evaluate("state.switching.confirmation"), false);
    assert.equal(f.evaluate("state.switching.phase"), "settling");
    f.evaluate(`sync.settled(${id}); sync.revealed(${id})`);
    assert.equal(f.evaluate("state.switching"), null);
    assert.equal(f.evaluate("state.openId"), "parent");
    assert.deepEqual(f.sent.map(command => command.type), ["conversation_delete"]);
  }
});

test("child delete parent-return cannot overwrite a newer explicit conversation or New Chat sequence", () => {
  for (const destination of ["newer", null]) {
    const f = childFixture(), deleteId = f.command.actionId;
    f.evaluate(`sync.open(${JSON.stringify(destination)})`);
    if (destination !== null) f.evaluate("sync.covered(state.switching.id)");
    assert.equal(f.evaluate("openSeq"), 8);
    assert.equal(f.evaluate("state.openId"), destination);
    const switchId = f.evaluate("state.switching?.id ?? null");
    f.receive({ type: "opened", conversationId: "parent", seq: 7 });
    f.receive(parentPath); f.receive(parentComposer);
    f.receive({ type: "conversation_delete", conversationId: "child", actionId: deleteId, success: true });
    f.evaluate(`sync.confirmationExited(${deleteId}); sync.settled(${deleteId}); sync.revealed(${deleteId})`);
    assert.equal(f.evaluate("state.openId"), destination);
    assert.equal(f.evaluate("openSeq"), 8);
    assert.equal(f.evaluate("state.switching?.id ?? null"), switchId);
    f.receive({ ...parentComposer, conversationId: destination, seq: 8 });
    if (destination !== null) f.receive({ ...parentPath, conversationId: destination, seq: 8,
      messages: [{ id: "newer-message", parentId: null }] });
    f.receive({ type: "opened", conversationId: "parent", seq: 7 });
    assert.equal(f.evaluate("state.openId"), destination);
    assert.equal(f.evaluate("state.composer.conversationId"), destination);
    if (destination !== null) assert.equal(f.evaluate("state.path[0].id"), "newer-message");
    assert.deepEqual(f.sent.map(command => command.type), ["conversation_delete", "open"]);
  }
});

function chatSyncFixture() {
  const f = fixture();
  f.evaluate('update({connectionId: "here"}); t.chatSyncFailed = "failed";');
  const reply = (patch = {}, command = f.sent.at(-1)) => f.evaluate(`receive(${JSON.stringify({
    ...command, success: true, available: true, requestId: "proof", device: "test", shared: false,
    paused: false, canRetry: false, ...patch,
  })}, 0)`);
  return { ...f, reply };
}

test("inspection tracks socket, sequence, menu owner and ticket without changing the open chat", () => {
  const { evaluate, sent, reply } = chatSyncFixture();
  evaluate('sync.chatSync("old"); sync.chatSync("row")');
  assert.deepEqual(sent.map(c => c.value), ["inspect", "inspect"]);
  assert.equal(sent[1].requestId, undefined);
  reply({}, sent[0]);
  for (const patch of [{ connectionId: "there" }, { seq: 9 }, { actionId: 8 }, { conversationId: "running" }]) reply(patch);
  assert.equal(evaluate("state.chatSync.pending"), true);
  reply();
  evaluate("const offer = state.chatSync");
  assert.equal(evaluate('sync.chatSync("running", "start", offer)'), null);
  assert.equal(evaluate('sync.chatSync("row", "start", {...offer})'), null);
  assert.equal(evaluate('sync.chatSync("row", "stop", offer)'), null);
  assert.equal(evaluate('sync.chatSync("row", "start", offer)'), sent[1].actionId);
  assert.equal(evaluate('sync.chatSync("row", "start", offer)'), null);
  assert.equal(evaluate('sync.chatSync("other")'), null);
  assert.equal(sent.length, 3);
  assert.equal(sent[2].requestId, "proof");
  reply({ shared: true, paused: true, requestId: "next" });
  assert.equal(evaluate('sync.chatSync("row", "retry", state.chatSync)'), null);
  assert.equal(evaluate('sync.chatSync("row", "stop", state.chatSync)'), sent[1].actionId);
  assert.equal(sent[3].requestId, "next");
  reply({ success: false, available: false });
  assert.equal(evaluate("state.chatSync"), null);
  assert.equal(evaluate("state.snackbar.message"), "failed");
  assert.equal(evaluate("state.openId"), "running");
  assert.equal(evaluate("state.pendingAction"), 0);
});

test("no mutation survives unavailable, paused, disconnect, reconnect or navigation", () => {
  const { evaluate, sent, reply } = chatSyncFixture();
  evaluate('sync.chatSync("row")');
  reply({ available: false });
  assert.equal(evaluate("state.chatSync"), null);
  assert.equal(evaluate("state.snackbar"), null);
  evaluate('sync.chatSync("row")');
  reply({ paused: true });
  assert.equal(evaluate('sync.chatSync("row", "start", state.chatSync)'), null);
  evaluate('sync.chatSync("row")');
  reply({ shared: true });
  assert.equal(evaluate('sync.chatSync("row", "retry", state.chatSync)'), null);
  evaluate('sync.chatSync("row")');
  reply({ shared: true, canRetry: true });
  evaluate('const saved = state.chatSync; update({connected:false})');
  assert.equal(evaluate('sync.chatSync("row", "retry", saved)'), null);
  evaluate('update({connected:true}); receive({type:"connection",connectionId:"replacement"}, 0)');
  assert.equal(evaluate('sync.chatSync("row", "retry", saved)'), null);
  assert.equal(evaluate("state.chatSync"), null);
  evaluate('sync.chatSync("row")');
  reply({ shared: true, canRetry: true });
  evaluate('sync.chatSync("row", "retry", state.chatSync)');
  assert.equal(sent.at(-1).value, "retry");
  evaluate('openSeq++; select("other")');
  reply({ shared: true });
  assert.equal(evaluate("state.chatSync"), null);
});
