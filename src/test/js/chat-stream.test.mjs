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
    assert.deepEqual(statuses, ["Thinking…", "Analyzing…"]);
    assert.equal(chunks.map(chunk => chunk.text).join(""), "🌧️\n\n  बारिश\r\ndata: <b>plain</b> ");
    assert.deepEqual(chunks.map(chunk => chunk.first), parts.length === 1 ? [true] : [true, false]);
  }
});

test("renders a burst of deltas in one update per read, without waiting for done", async () => {
  let server;
  const body = new ReadableStream({ start(controller) { server = controller; } });
  const response = new Response(body, { headers: { "Content-Type": "text/event-stream" } });
  const updates = [];
  const first = Promise.withResolvers();
  const result = readChatStream(response, assert.fail, (text, start) => {
    updates.push([text, start]);
    first.resolve();
  });
  server.enqueue(encode(frame({ type: "delta", text: "a" }).repeat(63)));
  await first.promise;
  assert.deepEqual(updates, [["a".repeat(63), true]]);
  server.enqueue(encode(frame({ type: "delta", text: "b" }) + frame({ type: "done", conversationId: "saved" })));
  assert.equal(await result, "saved");
  assert.deepEqual(updates[1], ["b", false]);
});

test("an error ends the stream without changing the selected conversation", async () => {
  const errors = [];
  const bytes = encode(frame({ type: "error", text: "Refresh the chat." }));
  assert.equal(await readChatStream(stream([bytes]), e => errors.push(e), assert.fail), null);
  assert.deepEqual(errors, ["Refresh the chat."]);
});

test("shows only Thinking or Analyzing while preparing a reply", async () => {
  const updates = [];
  const bytes = encode(frame({ type: "status", text: "LOOKING_UP" }) +
    frame({ type: "status", text: "GENERATING" }) +
    frame({ type: "status", text: "WRITING" }) +
    frame({ type: "status", text: "REVIEWING" }) +
    frame({ type: "status", text: "REVISING" }) +
    frame({ type: "status", text: "REVIEWING" }) +
    frame({ type: "delta", text: "Approved." }) +
    frame({ type: "done", conversationId: "saved" }));
  const id = await readChatStream(stream([bytes]), msg => updates.push(msg), text => updates.push(text));
  assert.equal(id, "saved");
  assert.deepEqual(updates, ["Analyzing…", "Thinking…", "Thinking…", "Analyzing…", "Thinking…", "Analyzing…", "Approved."]);
});

test("rejects truncated, empty and malformed replies", async () => {
  for (const input of [frame({ type: "delta", text: "partial" }), frame({ type: "done" }), "data:{bad}\n\n"]) {
    await assert.rejects(readChatStream(stream([encode(input)]), () => {}, () => {}));
  }
});
