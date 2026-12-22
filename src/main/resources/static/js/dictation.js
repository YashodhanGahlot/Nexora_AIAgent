export function setupDictation({ record, hint, setBusy, onTranscript }) {
  const cancelRecording = document.getElementById("cancelRecording");
  const audioType = navigator.mediaDevices?.getUserMedia && window.MediaRecorder &&
    ["audio/webm;codecs=opus", "audio/ogg;codecs=opus"].find(type => MediaRecorder.isTypeSupported(type));
  const sizeWarning = "Choose a recording up to 10 MB.";
  let recorder;

  async function transcribe(file) {
    if (!file?.size || file.size > 10 * 1024 * 1024) {
      hint.textContent = file?.size ? sizeWarning : "No audio captured. Try again.";
      setBusy(false);
      return;
    }
    setBusy(true);
    hint.textContent = "Analyzing…";
    try {
      const body = new FormData();
      body.append("file", file);
      const response = await fetch("/api/voice-to-text", { method: "POST", body });
      if (!response.ok) {
        const error = await response.json().catch(() => ({}));
        hint.textContent = response.status === 413 ? sizeWarning : error.error || "Could not transcribe the audio. Try again.";
        return;
      }
      const transcript = (await response.text()).trim();
      if (!transcript) {
        hint.textContent = "No speech detected. Please try again.";
        return;
      }
      onTranscript(transcript);
    } catch {
      hint.textContent = "Could not reach the transcription service. Try again.";
    } finally {
      setBusy(false);
    }
  }

  function stopRecording() {
    if (recorder?.state !== "recording") return;
    record.disabled = true;
    recorder.stop();
  }

  record.onclick = async () => {
    if (recorder) return stopRecording();
    setBusy(true);
    hint.textContent = "Waiting for microphone access…";
    let stream, timer;
    function release() {
      clearTimeout(timer);
      stream?.getTracks().forEach(track => track.stop());
      recorder = null;
      cancelRecording.onclick = null;
      cancelRecording.hidden = true;
      record.title = "Dictate message";
      record.setAttribute("aria-label", record.title);
      record.setAttribute("aria-pressed", false);
    }
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      recorder = new MediaRecorder(stream, { mimeType: audioType });
      const chunks = [];
      recorder.ondataavailable = event => chunks.push(event.data);
      recorder.onerror = () => {
        recorder.onstop = null;
        release();
        setBusy(false);
        hint.textContent = "Recording failed. Try uploading an audio file.";
      };
      cancelRecording.onclick = () => {
        recorder.ondataavailable = recorder.onerror = recorder.onstop = null;
        stopRecording();
        release();
        setBusy(false);
        hint.textContent = "Recording discarded.";
      };
      recorder.onstop = () => {
        release();
        const ext = audioType.includes("ogg") ? "ogg" : "webm";
        transcribe(new File(chunks, "recording." + ext, { type: audioType }));
      };
      recorder.start();
      timer = setTimeout(stopRecording, 60000);
      cancelRecording.hidden = false;
      record.title = "Stop and transcribe";
      record.setAttribute("aria-label", record.title);
      record.setAttribute("aria-pressed", true);
      record.disabled = false;
      hint.textContent = "Recording for up to one minute. Stop to transcribe, or discard with ×.";
    } catch {
      release();
      setBusy(false);
      hint.textContent = "Microphone unavailable. Check permissions or upload an audio file.";
    }
  };

  return { canRecord: Boolean(audioType), transcribe };
}
