const address = /(?:https?:\/\/|www\.)[^\s<>"‘’“”]+/gi;
const hasAddress = /(?:https?:\/\/|www\.)/i;
const linkRequest = /\b(?:urls?|links?|hyperlinks?|sources?|citations?|references?|web addresses?|official websites?)\b/i;
const requestVerb = /\b(?:give|show|send|share|include|provide|list|return|find|get|want|need|add|with|where|which|cite|what(?:'s| is| are) (?:your|the))\b/i;
const noLinks = /\b(?:without|no|omit|exclude|hide|skip|avoid|don'?t|do not|never)\b[^.!?\n]{0,50}\b(?:urls?|links?|sources?|citations?|references?)\b/i;

function wantsLinks(question) {
  const text = question.replace(address, "").replaceAll("’", "'").trim();
  if (noLinks.test(text)) return false;
  const request = text.replace(/\b(?:open source|source code|link between|(?:from|using|use) (?:\w+ ){0,2}sources?)\b/gi, "");
  return linkRequest.test(request) && (requestVerb.test(request)
    || /^(?:the )?(?:urls?|links?|sources?|references?|citations?)(?: (?:to|for|of)\b|(?: please)?[?!.]*$)/i.test(request));
}

function withoutAddresses(line) {
  const cleaned = line
    .replace(/\[([^\]]+)\]\((?:https?:\/\/|www\.)[^\s)]+\)/gi, "$1")
    .replace(/https?:\/\/open-meteo\.com\/?(?=\s|$)/gi, "Open-Meteo")
    .replace(/[(<](?:https?:\/\/|www\.)[^\s)>]+[)>]/gi, "")
    .replace(address, url => url.match(/[.,;!?]$/)?.[0] ?? "")
    .replace(/[ \t]+([.,;!?])/g, "$1")
    .replace(/[ \t]{2,}/g, " ")
    .trimEnd();
  return /^[\s*\-•.[\]():,]*$/.test(cleaned) || /^(?:\[\d+\]|\d+[.)])$/.test(cleaned) ? "" : cleaned;
}

function proseLines(answer) {
  let code = false;
  return answer.split("\n").map(line => {
    if (line.trimStart().startsWith("```")) code = !code;
    return { line, hasLinks: !code && hasAddress.test(line) };
  });
}

export function sourceUrls(answer) {
  const urls = new Set();
  for (const { line, hasLinks } of proseLines(answer)) {
    if (!hasLinks) continue;
    for (const [match] of line.matchAll(address)) {
      let value = match.replace(/[.,;:!?'*\]]+$/, "");
      // Drop a Markdown or prose wrapper, keeping parentheses in the page name.
      const extra = value.split(")").length - value.split("(").length;
      if (extra > 0 && value.endsWith(")".repeat(extra))) value = value.slice(0, -extra);
      try {
        const url = new URL(/^www\./i.test(value) ? "https://" + value : value);
        if (!url.username && !url.password && /^[\w.-]+\.[a-z]{2,}$/i.test(url.hostname)) urls.add(url.href);
      } catch {
        // Malformed text is never a clickable link.
      }
    }
  }
  return [...urls];
}

// Only change the display. Retain reviewed citations for follow-up questions.
export function replyText(question, answer, streaming = false) {
  if (wantsLinks(question)) return answer;
  // A delta can end partway through the start of a URL.
  if (streaming) answer = answer.replace(/\b(?:h|ht|htt|https?:?\/{0,2}|w{1,3}\.?)$/i, "");
  if (!hasAddress.test(answer)) return answer;

  const lines = proseLines(answer).map(({ line, hasLinks }) => hasLinks ? withoutAddresses(line) : line);
  const text = lines.join("\n").trimEnd()
    .replace(/(?:^|\n)\s*\**(?:sources?|links?|references?|citations?)\**:?\**$/i, "")
    .replace(/[ \t]+(?:sources?|links?|references?|citations?):$/i, "")
    .replace(/\n{3,}/g, "\n\n");
  return text || (streaming ? "" : "Sources for this reply");
}

export function showReply(reply, question, answer) {
  const body = document.createElement("span");
  body.textContent = replyText(question, answer);
  reply.replaceChildren(body);
  const urls = sourceUrls(answer);
  if (!urls.length || wantsLinks(question)) return;

  const toggle = document.createElement("button");
  toggle.type = "button";
  toggle.className = "source-toggle";
  const links = document.createElement("span");
  links.className = "source-links";
  for (const url of urls) {
    const link = document.createElement("a");
    link.href = url;
    link.textContent = url;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    links.append(link);
  }
  function expand(open) {
    links.hidden = !open;
    toggle.textContent = open ? "Hide sources" : "Show sources";
    toggle.setAttribute("aria-expanded", String(open));
  }
  expand(false);
  toggle.onclick = () => expand(links.hidden);
  body.append(toggle, links);
}
