const stages = {
  LOOKING_UP: "Analyzing…",
  GENERATING: "Thinking…",
  WRITING: "Thinking…",
  REVIEWING: "Analyzing…",
  REVISING: "Thinking…"
};

// POST carries the prompt and conversation ID. Read SSE frames independently of network boundaries.
export async function readChatStream(response, showStatus, appendText) {
  if (!response.headers.get("Content-Type")?.startsWith("text/event-stream")) {
    throw new Error("Unexpected response format");
  }
  const reader = response.body.pipeThrough(new TextDecoderStream("utf-8", { fatal: true })).getReader();
  let pending = "";
  let receivedText = false;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) throw new Error("Incomplete reply");
      const frames = (pending + value).split(/\r?\n\r?\n/);
      pending = frames.pop();
      // Render newly arrived text together without waiting for another read or animation frame.
      let text = "";
      for (const frame of frames) {
        const data = frame.split(/\r?\n/).filter(line => line.startsWith("data:"))
          .map(line => line.slice(5)).join("\n");
        if (!data) continue;
        const event = JSON.parse(data);
        if (event.type === "status" && !receivedText && !text && Object.hasOwn(stages, event.text)) {
          showStatus(stages[event.text]);
        } else if (event.type === "delta" && typeof event.text === "string" && event.text.length) {
          text += event.text;
        } else if (event.type === "done" && (receivedText || text)) {
          if (text) appendText(text, !receivedText);
          return event.conversationId;
        } else if (event.type === "error" && typeof event.text === "string") {
          showStatus(event.text);
          return null;
        } else {
          throw new Error("Invalid chat event");
        }
      }
      if (text) {
        appendText(text, !receivedText);
        receivedText = true;
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
  }
}
