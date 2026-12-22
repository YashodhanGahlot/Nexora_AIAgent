import { readChatStream } from "../chat-stream.js";
import { showDownload, showGeneratedFile } from "./attachments.js";
import { setupDictation } from "./dictation.js";
import { setupHistoryPanel } from "./history-panel.js";
import { replyText, showReply } from "./reply-text.js";

const scrollArea = document.getElementById("scroll");
const chatBox = document.getElementById("chatBox");
const questions = document.getElementById("questions");
const suggest = document.getElementById("suggest");
const reset = document.getElementById("reset");
const earlier = document.getElementById("earlier");
const historyList = document.getElementById("history");
const clearHistory = document.getElementById("clearHistory");
const theme = document.getElementById("theme");

const form = document.getElementById("chatForm");
const input = document.getElementById("userInput");
const send = document.getElementById("sendButton");
const recording = document.getElementById("recording");
const record = document.getElementById("record");
const style = document.getElementById("style");
const modes = document.querySelectorAll("#modes button");
const hint = document.querySelector("footer p");
const heading = document.querySelector("h1");
const intro = document.querySelector(".intro p");

const services = {
  chat: {
    heading: heading.textContent,
    intro: intro.textContent,
    placeholder: input.placeholder,
    hint: hint.textContent,
    progress: "Thinking…"
  },
  "text-to-image": {
    heading: "What should I draw?",
    intro: "Describe a scene and choose an image style.",
    placeholder: "Describe your image…",
    hint: "Images are created and screened on your Mac. Your prompt and style can be used in later replies.",
    progress: "Creating…"
  },
  "voice-to-text": {
    heading: "Transcribe a recording",
    intro: "Choose an audio file to turn into an editable chat message.",
    placeholder: "",
    hint: "Gemini transcribes up to 10 MB. Only the text you send is saved in chat."
  },
  "text-to-pdf": {
    heading: "Create a PDF",
    intro: "Paste your text. Line breaks are preserved.",
    placeholder: "Enter the text for your PDF…",
    hint: "Up to 2,000 characters. PDFs are saved in this chat. Gemini can use the source text.",
    progress: "Analyzing…"
  }
};

let mode = "chat";
let dictated = false;
let firstTurn = 1;

const historyPanel = setupHistoryPanel({
  historyList, clearHistory, openChat, hint, setBusy,
  onClear: () => resetChat("", { keepDraft: true })
});
const { canRecord, transcribe } = setupDictation({ record, hint, setBusy, onTranscript: insertTranscript });

function insertTranscript(transcript) {
  // Dictation updates the current draft. Only a later Send creates a chat turn.
  if (mode !== "chat") selectMode("chat");
  recording.value = "";
  input.value += (input.value && !/\s$/.test(input.value) ? " " : "") + transcript;
  dictated = true;
  input.focus();
  input.setSelectionRange(input.value.length, input.value.length);
  input.scrollTop = input.scrollHeight;
  hint.textContent = "Review your message, then press Send.";
}

function selectMode(value) {
  mode = value;
  const service = services[mode];
  const isChat = mode === "chat";
  const isVoice = mode === "voice-to-text";
  for (const button of modes) button.setAttribute("aria-pressed", button.value === mode);
  input.hidden = input.disabled = isVoice;
  recording.hidden = recording.disabled = !isVoice;
  record.hidden = !canRecord || (!isChat && !isVoice);
  style.hidden = mode !== "text-to-image";
  const chatting = scrollArea.classList.contains("chatting");
  showQuestions(isChat && !chatting);
  suggest.hidden = !isChat || !chatting;
  heading.textContent = service.heading;
  intro.textContent = service.intro;
  input.placeholder = service.placeholder;
  hint.textContent = service.hint;
  send.setAttribute("aria-label", isChat ? "Send prompt" : service.heading);
}

for (const button of modes) button.onclick = () => selectMode(button.value);
selectMode("chat");

function setBusy(busy) {
  send.disabled = reset.disabled = style.disabled = record.disabled = busy;
  recording.disabled = busy || mode !== "voice-to-text";
  historyList.inert = earlier.disabled = clearHistory.disabled = busy;
  for (const button of modes) button.disabled = busy;
}

theme.onclick = () => {
  const dark = document.documentElement.classList.toggle("dark");
  theme.setAttribute("aria-pressed", dark);
};

function showQuestions(visible) {
  questions.hidden = !visible;
  suggest.setAttribute("aria-expanded", visible);
}

suggest.onclick = () => {
  showQuestions(questions.hidden);
  if (!questions.hidden) {
    questions.querySelector("button").focus({ preventScroll: true });
    questions.scrollIntoView({ block: "start" });
  }
};

function setChatting(active) {
  if (scrollArea.classList.contains("chatting") === active) return;
  scrollArea.classList.toggle("chatting", active);
  // Keep one composer. Dock it below the message log after the first request.
  if (active) suggest.after(form);
  else questions.before(form);
}

function resetChat(id, { keepDraft = false } = {}) {
  for (const link of chatBox.querySelectorAll('a[download][href^="blob:"]')) URL.revokeObjectURL(link.href);
  chatBox.replaceChildren();
  firstTurn = 1;
  earlier.hidden = true;
  historyPanel.select(id);
  setChatting(Boolean(id));
  scrollArea.scrollTop = 0;
  if (!keepDraft) {
    form.reset();
    dictated = false;
  }
  selectMode(keepDraft ? mode : "chat");
  (input.hidden ? recording : input).focus();
}

const promptLabels = [...questions.querySelectorAll(".query")];
const starters = [
  { heading: services.chat.heading, prompts: promptLabels.map(label => label.textContent) },
  { heading: "What’s on your mind?", prompts: [
    "Write a thank-you note to a teacher.", "How do birds find their way home?",
    "Plan a picnic for two.", "How do I say “See you soon” in Italian?"
  ] },
  { heading: "Where shall we start?", prompts: [
    "Write a story in six words.", "Why does bread rise?",
    "Suggest three ways to use leftover rice.", "Teach me a greeting in Japanese."
  ] },
  { heading: "What are you curious about?", prompts: [
    "Write a riddle about the moon.", "Why do cats purr?",
    "Help me plan a screen-free evening.", "What does “déjà vu” mean?"
  ] },
  { heading: "What shall we explore?", prompts: [
    "Write a postcard from Mars.", "How do noise-cancelling earbuds work?",
    "Suggest a first project for a new coder.", "How do I order a coffee in Spanish?"
  ] },
  { heading: "What can we work on?", prompts: [
    "Draft a friendly dinner invitation.", "Why do ocean tides change?",
    "Give me a ten-minute drawing exercise.", "Teach me three useful phrases in Hindi."
  ] }
];
let starterIndex = 0;

reset.onclick = () => {
  starterIndex = (starterIndex + 1) % starters.length;
  const { heading, prompts } = starters[starterIndex];
  services.chat.heading = heading;
  promptLabels.forEach((label, index) => { label.textContent = prompts[index]; });
  resetChat("");
};

function addMessage(text, type, parent = chatBox, timestamp) {
  const message = document.createElement("p");
  message.className = "message " + type;
  message.textContent = text;
  if (timestamp) message.title = new Date(timestamp).toLocaleString();
  parent.appendChild(message);
  return message;
}

async function openChat(id, older = false) {
  setBusy(true);
  try {
    const url = "/api/conversations/" + encodeURIComponent(id);
    const response = await fetch(older ? url + "?beforeTurn=" + firstTurn : url);
    if (!response.ok) throw new Error();
    const turns = await response.json();
    if (!older) resetChat(id);
    const height = scrollArea.scrollHeight;
    const batch = document.createDocumentFragment();
    for (const turn of turns) {
      addMessage(turn.userMessage, turn.transcribed ? "user transcribed" : "user", batch, turn.sentAt);
      const reply = addMessage("", "bot", batch, turn.answeredAt);
      if (turn.attachmentType) {
        const file = url + "/turns/" + encodeURIComponent(turn.id) + "/file";
        showDownload(reply, file, turn.attachmentType === "image", turn.imageStyle);
      } else {
        showReply(reply, turn.userMessage, turn.assistantMessage);
      }
    }
    chatBox.prepend(batch);
    firstTurn = turns[0]?.turnNumber || 1;
    earlier.hidden = firstTurn <= 1;
    scrollArea.scrollTop = older ? scrollArea.scrollHeight - height : scrollArea.scrollHeight;
  } catch {
    hint.textContent = "Could not open that chat. Refresh to try again.";
  } finally {
    setBusy(false);
  }
}

earlier.onclick = () => openChat(historyPanel.activeId, true);

async function showChatReply(response, reply, question) {
  const output = document.createTextNode("");
  let answer = "";
  const id = await readChatStream(response, status => {
    if (reply.textContent !== status) reply.textContent = status;
  }, (text, first) => {
    const follow = scrollArea.scrollHeight - scrollArea.scrollTop - scrollArea.clientHeight < 60;
    if (first) {
      reply.classList.remove("pending");
      reply.replaceChildren(output);
    }
    answer += text;
    output.data = replyText(question, answer, true);
    if (follow) scrollArea.scrollTop = scrollArea.scrollHeight;
  });
  if (output.parentNode) {
    const follow = scrollArea.scrollHeight - scrollArea.scrollTop - scrollArea.clientHeight < 60;
    showReply(reply, question, answer);
    if (follow) scrollArea.scrollTop = scrollArea.scrollHeight;
  }
  return id;
}

async function requestError(response) {
  if (response.status === 409) return "This chat changed in another tab. Refresh and try again.";
  if (response.status === 404) return "This chat is unavailable. Start a new chat.";
  const error = await response.json().catch(() => ({}));
  return error.error || "Could not complete your request. Please try again.";
}

async function ask(query, transcribed = false) {
  if (!query || send.disabled) return;
  const image = mode === "text-to-image";
  const pdf = mode === "text-to-pdf";
  const path = "/api/" + mode + (image ? "?style=" + encodeURIComponent(style.value) : "");
  const headers = { "Content-Type": "text/plain;charset=UTF-8" };
  if (historyPanel.activeId) headers["X-Conversation-Id"] = historyPanel.activeId;
  if (mode === "chat") {
    headers.Accept = "text/event-stream";
    if (transcribed) headers["X-Transcribed"] = "true";
    hint.textContent = services.chat.hint;
  }

  setBusy(true);
  setChatting(true);
  showQuestions(false);
  suggest.hidden = true;
  addMessage(query, transcribed ? "user transcribed" : "user");
  const reply = addMessage(services[mode].progress, "bot pending");
  reply.setAttribute("aria-busy", "true");
  scrollArea.scrollTop = scrollArea.scrollHeight;

  try {
    const response = await fetch(path, { method: "POST", headers, body: query });
    if (!response.ok) {
      reply.textContent = await requestError(response);
      return;
    }
    const id = image || pdf
      ? await showGeneratedFile(response, reply, image, style.value)
      : await showChatReply(response, reply, query);
    if (id) {
      historyPanel.remember(id, query, Date.now());
      historyPanel.select(id);
      historyList.scrollTop = 0;
    }
  } catch {
    reply.textContent = mode === "chat" ? "The reply was interrupted. Check your chat history or try again."
      : "Something went wrong. Please try again.";
  } finally {
    reply.removeAttribute("aria-busy");
    reply.classList.remove("pending");
    setBusy(false);
    suggest.hidden = mode !== "chat";
    if (image || pdf) {
      reply.scrollIntoView({ block: reply.offsetHeight > scrollArea.clientHeight ? "start" : "nearest" });
    }
    if (window.matchMedia("(pointer: fine)").matches) input.focus();
  }
}

for (const button of questions.querySelectorAll("button")) {
  button.onclick = () => ask(button.querySelector(".query").textContent);
}

input.oninput = () => {
  if (!input.value.trim()) dictated = false;
};

input.onkeydown = event => {
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing && mode !== "text-to-pdf") {
    event.preventDefault();
    form.requestSubmit();
  }
};

form.onsubmit = event => {
  event.preventDefault();
  if (send.disabled) return;
  if (mode === "voice-to-text") {
    transcribe(recording.files[0]);
    return;
  }
  if (!input.value.trim()) return;
  const query = mode === "text-to-pdf" ? input.value : input.value.trim();
  const transcribed = mode === "chat" && dictated;
  input.value = "";
  dictated = false;
  ask(query, transcribed);
};

historyPanel.load();
