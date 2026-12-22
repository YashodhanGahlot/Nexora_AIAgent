const imageNames = new Map([["image/png", "nexora.png"], ["image/jpeg", "nexora.jpg"]]);
const pdfNames = new Map([["application/pdf", "nexora.pdf"]]);

export async function showGeneratedFile(response, reply, image, imageStyle) {
  const blob = await response.blob();
  const filename = (image ? imageNames : pdfNames).get(blob.type);
  if (!blob.size || !filename) throw new Error("Unexpected file format");
  showDownload(reply, URL.createObjectURL(blob), image, imageStyle, filename);
  return response.headers.get("X-Conversation-Id");
}

export function showDownload(reply, url, image, imageStyle, filename = "") {
  const attachment = document.createElement("span");
  attachment.className = "attachment";

  const open = document.createElement("a");
  open.href = url;
  open.target = "_blank";
  open.rel = "noopener noreferrer";

  const link = document.createElement("a");
  link.href = url.startsWith("blob:") ? url : url + "?download=true";
  link.download = filename;
  link.textContent = image ? "Download image" : "Download PDF";

  if (image) {
    const preview = document.createElement("img");
    preview.loading = "lazy";
    preview.width = preview.height = 768;
    preview.src = url;
    preview.alt = "Open generated image" + (imageStyle && imageStyle !== "auto" ? " (" + imageStyle + ")" : "");
    open.className = "preview";
    open.append(preview);
  } else {
    open.textContent = "Open PDF";
  }
  attachment.append(open, link);
  reply.replaceChildren(attachment);
}
