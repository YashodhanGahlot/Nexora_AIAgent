import assert from "node:assert/strict";
import test from "node:test";
import { readChatStream } from "../../main/resources/static/chat-stream.js";

function stream(bytes) {
  return new Response(new ReadableStream({
    start(controller) {
      for (const part of bytes) controller.enqueue(part);
      controller.close();
    }
  }), { headers: { "Content-Type": "text/event-stream;charset=UTF-8" } });
}

const frame = event => "data: " + JSON.stringify(event) + "\r\n\r\n";
const encode = text => new TextEncoder().encode(text);

test("preserves UTF-8, whitespace and literal SSE-looking text across arbitrary reads", async () => {
  const id = "3e6f82dc-4829-405d-99ef-3e1ac68904ff";
  const bytes = encode(": heartbeat\r\n\r\n" +
    frame({ type: "status", text: "WRITING" }) +
    frame({ type: "status", text: "REVIEWING" }) +
    frame({ type: "delta", text: "🌧️\n\n  बारिश" }) +
    frame({ type: "delta", text: "\r\ndata: <b>plain</b> " }) +
    frame({ type: "done", conversationId: id }));
  for (const parts of [[bytes], Array.from(bytes, b => Uint8Array.of(b))]) {
    const statuses = [], chunks = [];
    const result = await readChatStream(stream(parts), status => statuses.push(status),
      (text, first) => chunks.push({ text, first }));
    assert.equal(result, id);
    assert.deepEqual(statuses, ["Writing a reply…", "Checking the reply…"]);
    assert.deepEqual(chunks, [{ text: "🌧️\n\n  बारिश", first: true }, { text: "\r\ndata: <b>plain</b> ", first: false }]);
  }
});

test("an error ends the stream without changing the selected conversation", async () => {
  const errors = [];
  const bytes = encode(frame({ type: "error", text: "Refresh the chat." }));
  assert.equal(await readChatStream(stream([bytes]), e => errors.push(e), assert.fail), null);
  assert.deepEqual(errors, ["Refresh the chat."]);
});

test("shows lookup progress before an approved answer", async () => {
  const updates = [];
  const bytes = encode(frame({ type: "status", text: "LOOKING_UP" }) +
    frame({ type: "status", text: "REVIEWING" }) +
    frame({ type: "delta", text: "Approved." }) +
    frame({ type: "done", conversationId: "saved" }));
  const id = await readChatStream(stream([bytes]), msg => updates.push(msg), text => updates.push(text));
  assert.equal(id, "saved");
  assert.deepEqual(updates, ["Looking up sources…", "Checking the reply…", "Approved."]);
});

test("rejects truncated, empty and malformed replies", async () => {
  for (const input of [frame({ type: "delta", text: "partial" }), frame({ type: "done" }), "data:{bad}\n\n"]) {
    await assert.rejects(readChatStream(stream([encode(input)]), () => {}, () => {}));
  }
});
