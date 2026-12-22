#!/bin/bash
set -euo pipefail

if [[ "$(uname -s)" != Darwin || "$(uname -m)" != arm64 ]]; then
  echo "This installer requires an Apple Silicon Mac." >&2
  exit 1
fi

base="${NEXORA_MEDIA_IMAGE_HOME:-${NEXORA_IMAGE_HOME:-$HOME/.local/share/nexora/image}}"
mkdir -p "$base"
export UV_PYTHON_INSTALL_DIR="$base/python" UV_LINK_MODE=copy
export HF_HOME="$base/hf" HF_HUB_DISABLE_TELEMETRY=1 HF_HUB_DISABLE_IMPLICIT_TOKEN=1
export HF_HUB_DISABLE_XET=1 HF_HUB_DOWNLOAD_TIMEOUT=120

if command -v uv >/dev/null; then
  uv=uv
else
  uv="$base/bootstrap/bin/uv"
  if [[ ! -x "$uv" ]]; then
    python3 -m pip install --target "$base/bootstrap" --only-binary=:all: uv==0.14.0
  fi
fi

if [[ ! -x "$base/venv/bin/python" ]]; then
  "$uv" venv --python 3.12 "$base/venv"
fi
"$uv" pip install --python "$base/venv/bin/python" mflux==0.25.0
"$base/venv/bin/python" -I - "$base" <<'PY'
import sys
from pathlib import Path
from huggingface_hub import snapshot_download

base = Path(sys.argv[1])
snapshot_download(
    "filipstrand/Z-Image-Turbo-mflux-4bit",
    revision="b3a8f31115a11f2f9e2fa0bfbc8d78dcc3e6568b",
    local_dir=base / "model",
    allow_patterns=["tokenizer/*", "text_encoder/*", "transformer/*", "vae/*", "README.md"],
    max_workers=3,
)
snapshot_download(
    "Falconsai/nsfw_image_detection",
    revision="96cb0d0342c7afb80cab76ecc58b265fa44da256",
    local_dir=base / "safety",
    allow_patterns=["config.json", "model.safetensors", "preprocessor_config.json"],
)
print("Installed local image generation in", base)
PY
