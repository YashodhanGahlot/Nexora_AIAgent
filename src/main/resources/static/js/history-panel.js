export function setupHistoryPanel({ historyList, clearHistory, openChat, onClear, hint, setBusy }) {
  const historyPanel = document.getElementById("historyPanel");
  const historyToggle = document.getElementById("historyToggle");
  const historyItem = document.getElementById("historyItem");
  const historyState = document.getElementById("historyState");
  const clearDialog = document.getElementById("clearDialog");
  const cancelClear = document.getElementById("cancelClear");
  const confirmClear = document.getElementById("confirmClear");
  const clearError = document.getElementById("clearError");
  const historyDate = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });
  const compact = window.matchMedia("(max-width: 980px)");
  let conversationId = "";

  function showHistory(open) {
    if (open) {
      if (compact.matches) historyPanel.showModal();
      else historyPanel.show();
    } else {
      historyPanel.close();
    }
    historyToggle.setAttribute("aria-expanded", open);
    historyToggle.title = open ? "Close chat history" : "Open chat history";
    historyToggle.setAttribute("aria-label", historyToggle.title);
  }

  historyToggle.onclick = () => showHistory(!historyPanel.open);
  document.getElementById("closeHistory").onclick = () => showHistory(false);
  historyPanel.oncancel = event => {
    event.preventDefault();
    showHistory(false);
  };
  historyPanel.onclick = event => {
    if (event.target === historyPanel && compact.matches && event.clientX >= historyPanel.getBoundingClientRect().right) {
      showHistory(false);
    }
  };
  document.addEventListener("keydown", event => {
    if (event.key === "Escape" && historyPanel.open && !clearDialog.open) {
      event.preventDefault();
      showHistory(false);
      historyToggle.focus();
    }
  });
  compact.onchange = () => showHistory(false);

  clearHistory.onclick = () => {
    clearError.hidden = true;
    clearDialog.showModal();
  };
  cancelClear.onclick = () => clearDialog.close();
  clearDialog.oncancel = event => {
    if (confirmClear.disabled) event.preventDefault();
  };
  confirmClear.onclick = async () => {
    setBusy(true);
    clearError.hidden = true;
    cancelClear.disabled = confirmClear.disabled = true;
    confirmClear.textContent = "Clearing…";
    try {
      const response = await fetch("/api/conversations", { method: "DELETE" });
      if (response.status !== 204) throw new Error();
    } catch {
      clearError.hidden = false;
      return;
    } finally {
      setBusy(false);
      cancelClear.disabled = confirmClear.disabled = false;
      confirmClear.textContent = "Clear history";
    }
    clearDialog.close();
    if (compact.matches) showHistory(false);
    historyList.replaceChildren();
    clearHistory.hidden = true;
    historyState.textContent = "Your saved chats will appear here.";
    historyState.hidden = false;
    onClear();
    hint.textContent = "Chat history cleared.";
  };

  function select(id) {
    conversationId = id;
    for (const button of historyList.children) {
      if (button.value === id) button.setAttribute("aria-current", "true");
      else button.removeAttribute("aria-current");
    }
    if (id) sessionStorage.setItem("nexora.chat", id);
    else sessionStorage.removeItem("nexora.chat");
  }

  function remember(id, title, date) {
    let button = Array.from(historyList.children).find(item => item.value === id);
    if (!button) {
      button = historyItem.content.firstElementChild.cloneNode(true);
      button.value = id;
      button.title = Array.from(title).slice(0, 64).join("");
      button.querySelector("strong").textContent = button.title;
      button.onclick = () => {
        if (compact.matches) showHistory(false);
        if (id !== conversationId) openChat(id);
      };
    }
    const time = button.querySelector("time");
    const updated = new Date(date);
    time.dateTime = updated.toISOString();
    time.textContent = historyDate.format(updated);
    historyList.prepend(button);
    clearHistory.hidden = false;
    historyState.hidden = true;
  }

  async function load() {
    setBusy(true);
    try {
      const response = await fetch("/api/conversations");
      if (!response.ok) throw new Error();
      const chats = await response.json();
      for (const chat of chats.reverse()) remember(chat.id, chat.title, chat.updatedAt);
      if (!chats.length) historyState.textContent = "Your saved chats will appear here.";
      const id = sessionStorage.getItem("nexora.chat");
      if (chats.some(chat => chat.id === id)) await openChat(id);
    } catch {
      historyState.textContent = hint.textContent = "Chat history is unavailable. Refresh to try again.";
    } finally {
      setBusy(false);
    }
  }

  return {
    get activeId() { return conversationId; },
    select,
    remember,
    load
  };
}
