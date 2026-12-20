"""Step 4: first CatVTON run on one example, fully offline. Reports real time and peak VRAM.

- CatVTONPipeline exactly as the Space's app.py builds it (base model, attn_ckpt, version "mix"),
  except skip_safety_check=True (the pipeline would put the checker on the GPU; see bottom).
- Mask: TEMPORARY simple mask for this test only (SegFormer upper-clothes + arms, dilated).
  The real plan-B masker comes in step 5.
- Safety checker: run separately on the CPU (same diffusers class and weights) to show it works there.

Usage: .venv\\Scripts\\python scripts/first_inference.py --dtype bf16|fp16
"""
import argparse
import os
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATVTON = ROOT / "third_party" / "CatVTON"
os.environ["HF_HOME"] = str(ROOT / "weights" / "hf_home")
os.environ["HF_HUB_OFFLINE"] = "1"          # prove everything loads from local disk
os.environ["TRANSFORMERS_OFFLINE"] = "1"
sys.path.insert(0, str(CATVTON))
sys.path.insert(1, str(ROOT / "app"))

import numpy as np  # noqa: E402
import torch  # noqa: E402
from PIL import Image, ImageDraw, ImageFilter  # noqa: E402
from diffusers.image_processor import VaeImageProcessor  # noqa: E402
from huggingface_hub import snapshot_download  # noqa: E402

from model.pipeline import CatVTONPipeline  # noqa: E402  (CatVTON code, unmodified)
from utils import resize_and_crop, resize_and_padding  # noqa: E402  (CatVTON utils.py)

# Official stable-diffusion-v1-5/stable-diffusion-inpainting, safetensors only, assembled by
# scripts/download_weights.py (replaces app.py's booksforcharlie pickle .bin default, CVE-2025-32434).
BASE = str(ROOT / "weights" / "base_sd15_inpaint")
PERSON = CATVTON / "resource/demo/example/person/men/model_5.png"
GARMENT = CATVTON / "resource/demo/example/condition/upper/21514384_52353349_1000.jpg"


def temporary_upper_mask(person):
    """TEMPORARY (step 4 only): SegFormer upper-clothes(4) + left/right arm(14,15), dilated."""
    from transformers import SegformerForSemanticSegmentation, SegformerImageProcessor
    proc = SegformerImageProcessor.from_pretrained("mattmdjaga/segformer_b2_clothes")
    model = SegformerForSemanticSegmentation.from_pretrained("mattmdjaga/segformer_b2_clothes").eval()
    with torch.no_grad():
        logits = model(**proc(images=person, return_tensors="pt")).logits
    up = torch.nn.functional.interpolate(logits, size=person.size[::-1], mode="bilinear", align_corners=False)
    labels = up.argmax(1)[0].numpy()
    m = np.isin(labels, [4, 14, 15]).astype(np.uint8) * 255
    return Image.fromarray(m).filter(ImageFilter.MaxFilter(21))      # grow ~10 px


def cpu_safety_check(image):
    """Same checker class + weights as the pipeline, on the CPU in float32 (app/safety.py)."""
    from safety import CpuSafetyChecker
    return CpuSafetyChecker(BASE).is_nsfw(image)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dtype", choices=["bf16", "fp16"], default="bf16")
    ap.add_argument("--height", type=int, default=768)
    ap.add_argument("--width", type=int, default=576)
    ap.add_argument("--steps", type=int, default=30)
    a = ap.parse_args()
    dtype = {"bf16": torch.bfloat16, "fp16": torch.float16}[a.dtype]
    out = ROOT / "outputs" / "first"
    out.mkdir(parents=True, exist_ok=True)
    size = (a.width, a.height)

    t0 = time.perf_counter()
    torch.cuda.reset_peak_memory_stats()
    pipeline = CatVTONPipeline(base_ckpt=BASE, attn_ckpt=snapshot_download("zhengchong/CatVTON", allow_patterns=["mix-48k-1024/*"]),
                               attn_ckpt_version="mix", weight_dtype=dtype, use_tf32=True,
                               device="cuda", skip_safety_check=True)
    load_s = time.perf_counter() - t0
    load_peak = torch.cuda.max_memory_allocated() / 1024 ** 3

    person = resize_and_crop(Image.open(PERSON).convert("RGB"), size)       # as app.py
    garment = resize_and_padding(Image.open(GARMENT).convert("RGB"), size)  # as app.py
    mask = temporary_upper_mask(person)
    mask = VaeImageProcessor(vae_scale_factor=8, do_normalize=False, do_binarize=True,
                             do_convert_grayscale=True).blur(mask, blur_factor=9)   # as app.py

    torch.cuda.synchronize()
    torch.cuda.reset_peak_memory_stats()
    t0 = time.perf_counter()
    result = pipeline(image=person, condition_image=garment, mask=mask, num_inference_steps=a.steps,
                      guidance_scale=2.5, height=a.height, width=a.width,
                      generator=torch.Generator(device="cuda").manual_seed(42))[0]
    torch.cuda.synchronize()
    run_s = time.perf_counter() - t0
    run_peak = torch.cuda.max_memory_allocated() / 1024 ** 3

    tag = f"{a.dtype}_{a.height}x{a.width}_{a.steps}steps"
    result.save(out / f"result_{tag}.png")
    grid = Image.new("RGB", (a.width * 4 + 30, a.height + 40), "white")
    for i, im in enumerate([person, garment, mask.convert("RGB"), result]):
        grid.paste(im, (i * (a.width + 10), 40))
    ImageDraw.Draw(grid).text((10, 10), f"person | garment | temporary mask | result   {tag}   "
                              f"{run_s:.1f}s  peak VRAM {run_peak:.2f} GB", fill="black")
    grid.save(out / f"grid_{tag}.png")

    print(f"RESULT dtype={a.dtype} size={a.height}x{a.width} steps={a.steps}")
    print(f"RESULT load: {load_s:.1f} s, peak VRAM after load {load_peak:.2f} GB")
    print(f"RESULT inference: {run_s:.1f} s, peak VRAM during inference {run_peak:.2f} GB "
          f"(GPU total {torch.cuda.get_device_properties(0).total_memory / 1024 ** 3:.2f} GB)")
    print(f"RESULT saved {out / f'grid_{tag}.png'}")
    t0 = time.perf_counter()
    try:
        nsfw = cpu_safety_check(result)
        print(f"RESULT CPU safety check: nsfw={nsfw}, {time.perf_counter() - t0:.1f} s (incl. loading the checker)")
    except Exception as e:  # noqa: BLE001 - report, the try-on result is already saved
        print(f"RESULT CPU safety check FAILED: {type(e).__name__}: {str(e)[:200]}")


if __name__ == "__main__":
    main()
