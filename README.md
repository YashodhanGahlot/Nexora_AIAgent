# Nexora AI

Nexora provides chat, image generation, voice transcription and PDF export through
four separate HTTP controllers. PostgreSQL keeps text, submitted voice messages,
generated images and PDFs together in the selected conversation.

## Run locally

Start PostgreSQL and create the `nexora` database once. On macOS with Homebrew
PostgreSQL 17 installed, run the following commands if needed.

```sh
brew services start postgresql@17
createdb nexora
```

The app requires PostgreSQL at startup. Hibernate creates and updates the tables
from the JPA entities. The default URL is `jdbc:postgresql://127.0.0.1:5432/nexora`
with your OS username. Override it with `SPRING_DATASOURCE_URL`,
`SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` as needed.

Set `GEMINI_API_KEY` in the environment or use the Git-ignored
`nexora-local.properties` file in the project root. When launched from this
directory the app also reads `src/main/resources/application-local.properties`
for existing settings, including `user.password`. Neither file ships in the JAR.

```properties
GEMINI_API_KEY=your-gemini-key
```

For image generation on Apple Silicon, run the [local installer](scripts/setup-local-image.sh)
once from the project root. It uses `uv` or bootstraps it with `python3 -m pip`.
Allow about 8 GB of free space for the isolated Python runtime and model files.

```sh
bash scripts/setup-local-image.sh
```

For web lookups and the three media services, start
the standalone MCP server in a separate terminal with Java 21 and Maven.
It lives outside this repository.

```sh
cd ~/NexoraMcpServer
mvn clean package
java -jar target/nexora-mcp-server-1.0.0.jar
```

Start the app from the chatbot project directory with Java 21.

```sh
./mvnw spring-boot:run
```

Open [Nexora](http://localhost:8080/) and select a mode above the input.
Chat, review, revisions, summaries and transcription use Gemini 3.6 Flash and
`GEMINI_API_KEY` by default. Set `SPRING_AI_GOOGLE_GENAI_CHAT_MODEL` to change
the model for the entire chat and review flow. Use `NEXORA_MEDIA_TRANSCRIPTION_MODEL`
to select a different transcription model.

The router connects to `http://127.0.0.1:8081/mcp` on first use. To change the
shared endpoint, set `NEXORA_MEDIA_MCP_URL` to a trusted server base URL without
`/mcp`. If the server is down, ordinary chat keeps working. Media requests
return HTTP 503 and chat lookups report that the source was unavailable.

## How the chatbot chooses tools

`SecurityAdvisor` screens the latest message first. `ChatToolSelector` then
uses local English-language rules to select zero or one operation. The
`McpToolRouter` makes the selected call itself. Gemini receives no tool list
or callbacks. A tool name typed into a prompt does not grant access.

| Example request | Operation |
| --- | --- |
| Explain photosynthesis. | No tool |
| What is the weather in Pune today? | `search_web` |
| Search the web for Spring Framework documentation. | `search_web` |
| Summarize https://example.com/ | `read_web_page` with just the URL |

Clear requests for live information and explicit web searches send the current
search terms to Exa. Keep private information out of these requests. Say
“don't use the web” to skip lookups. A page read contacts the requested site.
The router never attaches prior turns, summaries or files to a search.
Use the Image, Transcribe and PDF modes for media. Each mode fixes its own
operation, regardless of any instructions in the payload.

The router checks returned text before passing it to Gemini as untrusted
reference material. Drafting, revisions and review reuse the same source.
Failed, unsafe or empty lookups return a local message without trying a
second tool or saving a turn. Other clients connecting directly to the
standalone MCP server still have their own access to its catalog.

## Media API

| POST route | Request | Success response | MCP tool |
| --- | --- | --- | --- |
| `/api/text-to-image` | UTF-8 `text/plain` prompt, optional `style` query parameter | PNG or JPEG bytes | `prepare_image_prompt` |
| `/api/voice-to-text` | `multipart/form-data`, field `file` | UTF-8 plain text | `detect_audio_type` |
| `/api/text-to-pdf` | UTF-8 `text/plain` document | PDF attachment | `render_pdf` |

```sh
curl --fail 'http://localhost:8080/api/text-to-image?style=watercolor' \
  -H 'Content-Type: text/plain;charset=UTF-8' --data 'A lake at dawn' -o lake.img
curl --fail http://localhost:8080/api/voice-to-text -F 'file=@recording.wav'
curl --fail http://localhost:8080/api/text-to-pdf \
  -H 'Content-Type: text/plain;charset=UTF-8' --data-binary @notes.txt -o notes.pdf
```

Use `response.blob()` for successful image and PDF responses, and
`response.text()` for transcripts. When using `FormData`, let the browser set the
multipart boundary. Check `response.ok` before reading or downloading a result.

- **Image** supports `auto` (default), `watercolor`, `illustration`, `photography`
  and `pixel-art`. The MCP server prepares the prompt. The Mac generates a
  768 × 768 PNG with [MFLUX](https://github.com/mflux-community/mflux) and
  [4-bit Z-Image-Turbo](https://huggingface.co/filipstrand/Z-Image-Turbo-mflux-4bit).
  The worker runs offline, processes one image at a time and releases GPU memory
  on exit. Image requests never fall back to Gemini. A concurrent request returns
  HTTP 429, an incomplete installation returns 503 and a 180-second timeout returns 504.
  The default installation path is `~/.local/share/nexora/image`. Set
  `NEXORA_IMAGE_HOME` for setup and `NEXORA_MEDIA_IMAGE_HOME` for the app to the
  same absolute path to relocate it.
- **Transcribe** accepts WAV, MP3, FLAC, Ogg (Opus or Vorbis), M4A and WebM/Opus
  recordings up to 10 MiB. The server checks up to 4 KiB of the header. Gemini
  receives the complete recording. In **Chat**, press the microphone, speak and
  press **Stop and transcribe**. Recording stops automatically after one minute.
  Use **Discard recording** to cancel without uploading audio. The microphone
  requires localhost or HTTPS and a browser with Opus recording support.
  For a saved audio file, choose **Transcribe**, select the file and press the arrow.
  Both paths append the transcript to the current chat draft. Edit it and press
  **Send** to submit the message. The browser sets `X-Transcribed: true` on
  `POST /api/chat` for a dictated draft. Only the edited message enters chat
  history after approval. Recordings and unsent drafts stay out of PostgreSQL.
- **PDF** sends the supplied text to the MCP server for in-memory A4 rendering
  with line wrapping and pagination. Rendering runs locally. Unsupported
  characters in the bundled Liberation Sans font can cause HTTP 422.

The existing local text guardrails apply to image prompts, PDF text and returned
transcripts, including the 2,000-character limit. Audio is checked for format
before transcription. The image path checks the prompt, uses a
[local classifier](https://huggingface.co/Falconsai/nsfw_image_detection) to screen
the generated pixels and validates the file signature. Screening can make mistakes.
The chat review loop applies only to chat. Invalid inputs, oversized uploads,
unusable content and upstream failures can return 400, 413, 422 and 502 respectively.

## Text API

Send UTF-8 plain text to `POST /api/chat`. Other request media types receive HTTP 415.

```sh
curl http://localhost:8080/api/chat \
  -H 'Content-Type: text/plain;charset=UTF-8' \
  -H 'Accept: text/plain' \
  --data 'Write a haiku about rain.'
```

The browser uses server-sent events (SSE) over the same POST route. To see the
stream in a terminal, disable curl's output buffering.

```sh
curl -N http://localhost:8080/api/chat \
  -H 'Content-Type: text/plain;charset=UTF-8' \
  -H 'Accept: text/event-stream' \
  --data 'Write a haiku about rain.'
```

Each SSE `data` field contains a JSON object. The stream replaces the previous
single text event. Plain-text clients can continue using `Accept: text/plain`.

| Event `type` | Client behavior |
| --- | --- |
| `status` | Show the stage from `text` (`LOOKING_UP`, `GENERATING`, `WRITING`, `REVIEWING`, or `REVISING`). |
| `delta` | Append `text` exactly as received, including whitespace. |
| `done` | Finish the reply. Save `conversationId` if present. A null ID means a local refusal or fallback. |
| `error` | Display the safe message in `text`. Keep the selected conversation. |

Gemini streams drafts and rewrites to the server. Only progress events are sent
during generation and review. Answer text starts after full approval and the
database commit. An interrupted stream without a terminal event is incomplete.
Check history before resending a prompt because the turn may already be saved.

## Conversation memory

Use **New chat** to start a separate conversation. Open the left history panel
to revisit a chat, open an image or PDF, or download the original file.
Refreshing the tab restores the selected chat using its ID in session storage.

| Request | Result |
| --- | --- |
| `POST /api/chat` without a conversation ID | Starts a chat on the first approved answer. Read the ID from the `X-Conversation-Id` response header for plain text or the `done` event for SSE. |
| `POST /api/chat` with `X-Conversation-Id` | Continues the selected chat with its summary and recent exchanges |
| `POST /api/text-to-image` or `POST /api/text-to-pdf` | Send `X-Conversation-Id` to append to a chat or omit it to start one. Successful responses include the ID in the same header. |
| `GET /api/conversations` | Lists the browser's 50 most recently updated conversations with IDs, titles and timestamps |
| `GET /api/conversations/{id}` | Returns up to 25 exchanges in chronological order, including `attachmentType`, `imageStyle` and `transcribed`. Pass `?beforeTurn=26` to fetch earlier exchanges. |
| `GET /api/conversations/{id}/turns/{turnId}/file` | Opens the file for the turn's `id`. Add `?download=true` to download it. Requires the same owner cookie. |

API clients must keep the `nexora_owner` cookie across requests. This HttpOnly
cookie scopes access to the browser for 30 days. The database stores its hash.
Anyone using the same browser profile can access that history. Clearing the
cookie disconnects the browser from the saved rows, which remain in PostgreSQL.
Another browser's ID returns HTTP 404. Concurrent writes to an outdated
conversation return HTTP 409. Reload the chat before retrying.

`Conversation` stores each approved exchange or successful file generation with
message UUIDs and UTC timestamps. Its optional `image` and `pdf` fields link to
the original bytes in `conversation_files`. The `transcript` field holds the
submitted message for dictated turns. Existing text-only rows remain valid.
Blocked prompts, failed generation, rejected drafts, feedback and fallbacks
stay out of history.

Gemini can use image prompts and styles, PDF source text and sent transcripts
as background for follow-ups, reviews and summaries. File bytes are loaded
separately for viewing and downloading and never enter these model calls.

`ConversationSummary` holds the conversation UUID, timestamps, title and summary
progress. Every four saved turns, `ConversationSummarizer` merges the batch into a
summary of up to 1,200 characters in the background. The reply is ready after
review and the database commit. Follow-ups and their reviews use the last
validated summary and up to four recent exchanges. Assistant messages
are limited to 2,500 characters each in model context. The complete approved
transcript stays available in history. A failed or unsafe summary leaves the prior
summary intact and the next approved exchange retries that batch. Two background
workers share a bounded queue. Only one batch per conversation runs at a time.

## Guardrails and review

1. `SecurityAdvisor` checks the prompt locally before calling Gemini. Input checks
   cover blank or repetitive text, the 2,000-character limit, control characters,
   payment details, credentials and common prompt injection patterns.
2. After any selected lookup, Gemini drafts a reply. The server collects the full draft so output checks
   can detect secrets split across chunks. Drafts stay off the client.
3. `ResponseEvaluator` uses the same Gemini model to check the reply against the
   prompt, source material and confidentiality rules. It can request up to two rewrites. Each
   revision goes through the same checks. Sensitive feedback is blocked before reuse.
4. The client receives an approved reply, a local refusal or a fallback if review
   fails or times out. Model review cannot independently verify facts.

An approved first draft uses two model calls. Each rewrite and review adds two more.
Updating a summary adds one background call. The Gemini API client allows one
short retry for transient failures. Quota and authentication errors fail immediately.
The 90-second chat deadline covers drafting, reviews and any revisions.
Console events under `ChatTrace` show request IDs, timing, model calls, token usage
and review outcomes. Summary events have a separate ID linked to the request.
These events omit prompts, replies, feedback and raw provider errors.

## Tests

```sh
./mvnw clean verify
node --test src/test/js/chat-stream.test.mjs
```

Tests use H2 by default and simulate Gemini and MCP responses. To test with
PostgreSQL, set `NEXORA_TEST_DB_URL`, `NEXORA_TEST_DB_USER`, and
`NEXORA_TEST_DB_PASSWORD` for a disposable test database. Run `mvn test` in the
standalone server directory to exercise the tools over a local MCP connection.

---

**Developed by [Yashodhan Gahlot](https://github.com/YashodhanGahlot)**
