"""Local, single-request worker. The prompt is only read from standard input."""
import gc
import secrets
import sys
from pathlib import Path

import mlx.core as mx
import torch
from mflux.models.z_image.variants.z_image import ZImage
from transformers import AutoImageProcessor, AutoModelForImageClassification


@torch.inference_mode()
def safe_to_show(image):
    processor = AutoImageProcessor.from_pretrained("safety", local_files_only=True)
    checker = AutoModelForImageClassification.from_pretrained("safety", local_files_only=True)
    inputs = processor(images=image, return_tensors="pt")
    probabilities = checker(**inputs).logits.softmax(dim=-1)
    return probabilities[0, int(checker.config.label2id["normal"])].item() >= 0.8


def main():
    prompt = sys.stdin.buffer.read().decode("utf-8")
    model = ZImage(model_path=str(Path("model").resolve()), quantize=4)
    image = model.generate_image(
        seed=secrets.randbits(32), prompt=prompt, height=768, width=768, num_inference_steps=9
    ).image
    del model
    gc.collect()
    mx.clear_cache()
    if image.size != (768, 768) or not safe_to_show(image):
        sys.exit(42)
    # Save only the pixels. MFLUX's metadata would include the prompt.
    image.info.clear()
    image.save(sys.argv[1], format="PNG", compress_level=2)


if __name__ == "__main__":
    main()
