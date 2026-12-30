// Both menu surfaces address a conversation independently of the selected chat.
// The socket owner supplies the live view on each call, never a captured render.
export function previewDelete({ state, openSeq, send, update, nextId }, conversationId, messageId) {
  const command = { type: "conversation_delete_preview", conversationId, messageId, actionId: nextId(),
    connectionId: state.connectionId, seq: openSeq };
  if (!state.connected || !state.connectionId || state.conversationDelete || state.switching || !send(command)) return null;
  update({ deletePreview: command });
  return command.actionId;
}

export function deleteConversation({ state, openSeq, send, update, nextId }, conversationId, preview) {
  if (!state.connected || state.conversationDelete || state.switching || !preview?.requestId || preview !== state.deletePreview ||
      preview.connectionId !== state.connectionId || preview.seq !== openSeq || preview.conversationId !== conversationId) return null;
  const command = { type: "conversation_delete", conversationId, actionId: nextId(),
    connectionId: state.connectionId, seq: openSeq, requestId: preview.requestId };
  if (conversationId === state.openId) {
    update({ deletePreview: null, conversationDelete: command, conversationDeleteResult: null,
      switching: { id: command.actionId, command, phase: "covering", confirmation: true } });
  } else {
    if (!send(command)) return null;
    update({ deletePreview: null, conversationDelete: command, conversationDeleteResult: null });
  }
  return command;
}

function allows(offer, value) {
  switch (value) {
    case "start": return !offer.shared && !offer.paused;
    case "stop": return offer.shared;
    case "retry": return offer.shared && !offer.paused && offer.canRetry;
    default: return false;
  }
}

// The host holds one ticket per socket. Opening another menu supersedes a read,
// but cannot interrupt a grant change. Never queue changes for a later connection.
export function requestChatSync({ state, openSeq, send, update, nextId }, conversationId, value, offer) {
  const { connected, connectionId, chatSync } = state;
  if (!connected || !connectionId || !conversationId || state.switching || state.openStatus === "loading" ||
      (chatSync?.pending && chatSync.value !== "inspect")) return null;
  const inspect = value === "inspect";
  if (!inspect && (!offer || offer !== chatSync || offer.pending || !offer.requestId ||
      offer.connectionId !== connectionId || offer.seq !== openSeq ||
      offer.conversationId !== conversationId || !allows(offer, value))) return null;
  const actionId = nextId();
  const target = { connectionId, conversationId, seq: openSeq, actionId };
  if (!send({ type: "conversation_sync", ...target, value, ...(!inspect && { requestId: offer.requestId }) })) return null;
  const inspectionId = inspect ? actionId : offer.inspectionId;
  update({ chatSync: { ...(!inspect && offer), ...target, requestId: null, value, inspectionId, pending: true } });
  return inspectionId;
}

export function receiveChatSync({ state, openSeq, update }, event, failed) {
  const request = state.chatSync;
  if (!state.connected || !request?.pending || event.connectionId !== state.connectionId ||
      event.connectionId !== request.connectionId || event.seq !== openSeq || event.seq !== request.seq ||
      event.actionId !== request.actionId || event.conversationId !== request.conversationId) return;
  if (event.success === true && event.available === true &&
      typeof event.shared === "boolean" && typeof event.paused === "boolean" &&
      typeof event.device === "string" && event.device.trim() &&
      typeof event.requestId === "string" && event.requestId.trim()) {
    update({ chatSync: { ...event, canRetry: event.canRetry === true, inspectionId: request.inspectionId, pending: false } });
  } else {
    update({ chatSync: null });
    if (event.success !== true || request.value !== "inspect" || event.available !== false) failed();
  }
}

export function menuSyncOffer(chatSync, menu) {
  if (!menu?.inspectionId || chatSync?.inspectionId !== menu.inspectionId ||
      chatSync.conversationId !== menu.conversationId || !chatSync.available) return null;
  return chatSync;
}
