import assert from "node:assert/strict";
import test from "node:test";
import { replyText, sourceUrls } from "../../main/resources/static/js/reply-text.js";

const answer = "The release is available.";
const cited = answer + "\n\n**Sources:**\n- https://example.org/releases\n- https://example.org/news";

test("keeps each source once in citation order with its query and fragment", () => {
  const urls = sourceUrls(cited + "\n[Release](https://example.org/releases)\n"
    + "(https://example.org/wiki/ABC_(film)). www.example.org/?id=1&v=2#section");
  assert.deepEqual(urls, ["https://example.org/releases", "https://example.org/news",
    "https://example.org/wiki/ABC_(film)", "https://www.example.org/?id=1&v=2#section"]);
});

test("does not link code samples, credentials, invalid addresses or non-web schemes", () => {
  assert.deepEqual(sourceUrls("Hello"), []);
  assert.deepEqual(sourceUrls("```sh\ncurl https://example.org/api\n```\n"
    + "javascript:alert(1) https://127.0.0.1 https://user:pwd@example.org https://?"), []);
});

test("hides the entire source list by default, including opt-outs", () => {
  for (const question of ["Latest news?", "Find open source tools", "Give me news from trusted sources", "Give me the latest news without URLs",
    "Don't include links", "Show me an update, no sources", "Summarize https://example.org/links"]) {
    assert.equal(replyText(question, cited), answer, question);
  }
});

test("shows the reviewed answer unchanged for explicit link requests", () => {
  for (const question of ["Share the URL", "URL for this article", "Include source links", "Sources?", "Links please",
    "What are your sources?", "Find the official website", "Show me the news with citations"]) {
    assert.equal(replyText(question, cited), cited, question);
  }
});

test("no raw URL flashes even when split across streaming frames", () => {
  for (let i = 1; i <= cited.length; i++) {
    const partial = cited.slice(0, i);
    assert.doesNotMatch(replyText("What's new?", partial, true), /https?|example\.org/i);
    assert.equal(replyText("Send me the links", partial, true), partial);
  }
});

test("keeps meaningful text, punctuation, code examples and weather credit", () => {
  assert.equal(replyText("What's new?", answer + " https://example.org/releases"), answer);
  assert.equal(replyText("What's new?", "The [release](https://example.org) is here."), "The release is here.");
  assert.equal(replyText("What's new?", "Now available (https://example.org)."), "Now available.");
  assert.equal(replyText("Weather?", "Sunny.\n\nhttps://open-meteo.com/"), "Sunny.\n\nOpen-Meteo");
  const code = "```sh\ncurl https://example.org/api\n```";
  assert.equal(replyText("Write a curl example", code), code);
  assert.equal(replyText("Hello", "  unchanged text\n"), "  unchanged text\n");
});
