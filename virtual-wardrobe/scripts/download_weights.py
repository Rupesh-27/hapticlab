"""One-time download of every pretrained weight the demo needs (run with internet ON).

Everything goes into the Hugging Face cache inside this project (weights/hf_home), so the
repo IDs used in CatVTON's own code (e.g. "stabilityai/sd-vae-ft-mse") resolve from local disk
later with HF_HUB_OFFLINE=1. Only the files the demo uses are downloaded (allow_patterns).

Base model: the official stable-diffusion-v1-5/stable-diffusion-inpainting, SAFETENSORS files only
(no pickle .bin: loading pickles needs torch >= 2.6 in transformers 5, CVE-2025-32434, and a pickle can
run code). CatVTON loads "unet/diffusion_pytorch_model.safetensors" without a variant, so the fp16
files are linked under the standard names into weights/base_sd15_inpaint (used as base_ckpt).

Usage:  .venv\\Scripts\\python scripts/download_weights.py [--plan-a]
"""
import argparse
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
os.environ.setdefault("HF_HOME", str(ROOT / "weights" / "hf_home"))   # must be set before importing huggingface_hub

from huggingface_hub import HfApi, snapshot_download  # noqa: E402

MAX_FILE = 5 * 1024 ** 3     # hard rule: ask before any single file over 5 GB

# (repo_id, files to fetch, why). Names read from CatVTON's app.py / model/pipeline.py.
REPOS = [
    ("stable-diffusion-v1-5/stable-diffusion-inpainting",  # official SD 1.5 inpainting (safetensors)
     ["model_index.json", "scheduler/*", "feature_extractor/*", "unet/config.json",
      "unet/diffusion_pytorch_model.fp16.safetensors", "safety_checker/config.json",
      "safety_checker/model.fp16.safetensors"],
     "SD 1.5 inpainting: scheduler + UNet (try-on), feature_extractor + safety_checker (NSFW filter)"),
    ("stabilityai/sd-vae-ft-mse",                           # model/pipeline.py line 40
     ["config.json", "diffusion_pytorch_model.safetensors"], "VAE used by CatVTONPipeline"),
    ("zhengchong/CatVTON",                                  # attn_ckpt, version "mix" -> mix-48k-1024
     ["mix-48k-1024/*"], "CatVTON try-on attention weights"),
    ("mattmdjaga/segformer_b2_clothes",
     ["config.json", "preprocessor_config.json", "model.safetensors"], "clothes parser (garment type + plan B masks)"),
]
PLAN_A = ("zhengchong/CatVTON", ["DensePose/*", "SCHP/*"], "AutoMasker (plan A, needs detectron2 / WSL2)")


BASE_DIR = ROOT / "weights" / "base_sd15_inpaint"
# local file -> file in the official snapshot
BASE_LAYOUT = {
    "model_index.json": "model_index.json",
    "scheduler/scheduler_config.json": "scheduler/scheduler_config.json",
    "feature_extractor/preprocessor_config.json": "feature_extractor/preprocessor_config.json",
    "unet/config.json": "unet/config.json",
    "unet/diffusion_pytorch_model.safetensors": "unet/diffusion_pytorch_model.fp16.safetensors",
    "safety_checker/config.json": "safety_checker/config.json",
    "safety_checker/model.safetensors": "safety_checker/model.fp16.safetensors",
}


def assemble_base(snapshot):
    """Build weights/base_sd15_inpaint with standard file names (hard links: no extra disk space)."""
    for local, src in BASE_LAYOUT.items():
        dst, src = BASE_DIR / local, (Path(snapshot) / src).resolve()   # cache files may be symlinks: link the real file
        dst.parent.mkdir(parents=True, exist_ok=True)
        if dst.exists():
            dst.unlink()
        try:
            os.link(src, dst)
        except OSError:
            import shutil
            shutil.copy2(src, dst)
    print(f"  assembled base_ckpt folder: {BASE_DIR}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--plan-a", action="store_true", help="also fetch DensePose + SCHP for AutoMasker")
    a = ap.parse_args()
    repos = REPOS + ([PLAN_A] if a.plan_a else [])
    api = HfApi()
    grand = 0
    for repo, patterns, why in repos:
        # Check sizes first (hard rule 3).
        info = api.model_info(repo, files_metadata=True)
        import fnmatch
        files = [s for s in info.siblings if any(fnmatch.fnmatch(s.rfilename, p) for p in patterns)]
        big = [s for s in files if (s.size or 0) > MAX_FILE]
        if big:
            sys.exit(f"{repo}: {[b.rfilename for b in big]} is over 5 GB, ask before downloading")
        size = sum(s.size or 0 for s in files)
        print(f"\n{repo} ({why}): {len(files)} files, {size / 1e6:.1f} MB")
        path = snapshot_download(repo_id=repo, allow_patterns=patterns)
        on_disk = sum(f.stat().st_size for f in Path(path).rglob("*") if f.is_file())
        print(f"  -> {path}  ({on_disk / 1e6:.1f} MB on disk)")
        grand += on_disk
        if repo.startswith("stable-diffusion-v1-5/"):
            assemble_base(path)
    print(f"\nTOTAL weights on disk: {grand / 1e9:.2f} GB   (HF_HOME={os.environ['HF_HOME']})")


if __name__ == "__main__":
    main()
