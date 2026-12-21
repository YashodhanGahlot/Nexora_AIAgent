const stages = {
  LOOKING_UP: "Looking up sources…",
  GENERATING: "Waiting for Gemini…",
  WRITING: "Writing a reply…",
  REVIEWING: "Checking the reply…",
  REVISING: "Revising the reply…"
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
      for (const frame of frames) {
        const data = frame.split(/\r?\n/).filter(line => line.startsWith("data:"))
          .map(line => line.slice(5)).join("\n");
        if (!data) continue;
        const event = JSON.parse(data);
        if (event.type === "status" && !receivedText && Object.hasOwn(stages, event.text)) {
          showStatus(stages[event.text]);
        } else if (event.type === "delta" && typeof event.text === "string" && event.text.length) {
          await appendText(event.text, !receivedText);
          receivedText = true;
        } else if (event.type === "done" && receivedText) {
          return event.conversationId;
        } else if (event.type === "error" && typeof event.text === "string") {
          showStatus(event.text);
          return null;
        } else {
          throw new Error("Invalid chat event");
        }
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
  }
}
