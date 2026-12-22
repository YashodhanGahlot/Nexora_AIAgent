export function setupHistoryPanel({ historyList, openChat, hint, setBusy }) {
  const historyPanel = document.getElementById("historyPanel");
  const historyToggle = document.getElementById("historyToggle");
  const historyItem = document.getElementById("historyItem");
  const historyState = document.getElementById("historyState");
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
    if (event.key === "Escape" && historyPanel.open) {
      event.preventDefault();
      showHistory(false);
      historyToggle.focus();
    }
  });
  compact.onchange = () => showHistory(false);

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
