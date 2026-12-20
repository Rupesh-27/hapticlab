"""Try-on engine: garment type -> person check -> plan-B mask -> CatVTON -> CPU safety check.

Load once (TryOnEngine()), then call run() per request. Nothing is saved to disk here.
"""
import os
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
os.environ.setdefault("HF_HOME", str(ROOT / "weights" / "hf_home"))
os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["TRANSFORMERS_OFFLINE"] = "1"
sys.path.insert(0, str(ROOT / "app"))
# Block TensorFlow in this process. mediapipe imports it only for a docs helper (and skips it when
# missing), but it is installed in the shared system packages (fabric-model). Having TensorFlow's and
# PyTorch's CPU math libraries in one process caused random segfaults in CPU ops (SegFormer, safety
# checker). Only this process is affected; fabric-model still uses TensorFlow normally.
sys.modules.setdefault("tensorflow", None)
sys.path.insert(1, str(ROOT / "third_party" / "CatVTON"))

import cv2  # noqa: E402
import numpy as np  # noqa: E402
import torch  # noqa: E402
from PIL import Image  # noqa: E402
from diffusers.image_processor import VaeImageProcessor  # noqa: E402
from huggingface_hub import snapshot_download  # noqa: E402

from garment_type import HELD_WARNING, crop_region, detect_garment_type  # noqa: E402
from masking import PersonAnalyzer, PlanBMasker, check_person  # noqa: E402
from model.pipeline import CatVTONPipeline  # noqa: E402  (CatVTON code, unmodified)
from safety import BLOCKED_MESSAGE, CpuSafetyChecker  # noqa: E402
from segformer import ClothesParser  # noqa: E402
from utils import resize_and_crop, resize_and_padding  # noqa: E402  (CatVTON utils.py)

BASE = str(ROOT / "weights" / "base_sd15_inpaint")
SIZES = {"768x576": (768, 576), "1024x768": (1024, 768)}   # height x width


class TryOnEngine:
    def __init__(self, dtype=torch.bfloat16):
        self.pipeline = CatVTONPipeline(
            base_ckpt=BASE, attn_ckpt=snapshot_download("zhengchong/CatVTON", allow_patterns=["mix-48k-1024/*"]),
            attn_ckpt_version="mix", weight_dtype=dtype, use_tf32=True, device="cuda", skip_safety_check=True)
        self.parser = ClothesParser(device="cuda")   # on CPU it segfaulted (oneDNN conv) after 1024x768 runs
        self.analyzer = PersonAnalyzer(self.parser)
        self.masker = PlanBMasker(self.parser, self.analyzer)
        self.safety = CpuSafetyChecker(BASE)
        self.blur = VaeImageProcessor(vae_scale_factor=8, do_normalize=False, do_binarize=True,
                                      do_convert_grayscale=True)

    def _one(self, person, garment, kind, steps, h, w, seed):
        """One CatVTON pass. Returns (result, mask) or (None, error message)."""
        lm, n_faces, labels = self.analyzer.analyze(person)
        error = check_person(lm, n_faces, kind)
        if error:
            return None, error
        masks, _, _ = self.masker.masks(person, labels=labels, lm=lm)
        mask = Image.fromarray((masks[kind] * 255).astype(np.uint8))
        mask = self.blur.blur(mask, blur_factor=9)                         # as CatVTON app.py
        garment = resize_and_padding(garment, (w, h))                      # as CatVTON app.py
        result = self.pipeline(image=person, condition_image=garment, mask=mask,
                               num_inference_steps=steps, guidance_scale=2.5, height=h, width=w,
                               generator=torch.Generator(device="cuda").manual_seed(seed))[0]
        # Paste the ORIGINAL pixels back outside the mask (soft edge from the blurred mask). The VAE
        # re-draws the whole photo and smooths it (face, skin, tattoos, background look "polished");
        # this keeps everything outside the garment area exactly as in the input photo.
        # Alpha = the hard mask grown by the blur width, then blurred: the soft edge falls OUTSIDE the
        # repainted area, so no 50/50 mix of old garment colour is left along the garment border.
        hard = np.asarray(mask.convert("L")) > 127
        grow = max(3, int(0.02 * w)) | 1
        hard = cv2.dilate(hard.astype(np.uint8) * 255, np.ones((grow, grow), np.uint8))
        m = cv2.GaussianBlur(hard, (0, 0), grow / 3).astype(np.float32)[..., None] / 255.0
        result = Image.fromarray((np.asarray(person, np.float32) * (1 - m)
                                  + np.asarray(result, np.float32) * m).round().astype(np.uint8))
        return result, mask

    def run(self, person, garment, garment_type="auto", steps=20, size="768x576", seed=42, garment2=None):
        """person, garment(, garment2): PIL images. garment_type: auto | upper | lower | overall.
        Returns dict with result (PIL or None), message, detected type, masks, time, peak VRAM."""
        h, w = SIZES[size]
        t0 = time.perf_counter()
        torch.cuda.reset_peak_memory_stats()
        person = resize_and_crop(person.convert("RGB"), (w, h))            # as CatVTON app.py
        garment = garment.convert("RGB")

        detected, shares = garment_type, {}
        if garment_type == "auto":
            detected, jobs, shares = detect_garment_type(self.parser, garment)
            if detected == "unknown":
                return {"result": None, "message": "Could not tell the garment type. Please choose it.",
                        "detected": detected, "shares": shares}
        else:
            # user chose the type: still clean the garment photo (garment pixels on white)
            _, auto_jobs, shares = detect_garment_type(self.parser, garment)
            jobs = [(garment_type, auto_jobs[0][1] if len(auto_jobs) == 1 else garment)]
        if garment2 is not None:                                           # two garments: lower first
            g2_type, g2_jobs, _ = detect_garment_type(self.parser, garment2.convert("RGB"))
            jobs = sorted(jobs + g2_jobs, key=lambda j: 0 if j[0] == "lower" else 1)

        current, masks = person, []
        for kind, g in jobs:                                               # outfit: lower, then upper
            current, mask = self._one(current, g, kind, steps, h, w, seed)
            if current is None:
                return {"result": None, "message": mask, "detected": detected, "shares": shares}
            masks.append(mask)

        warning = HELD_WARNING if shares.get("held_in_hand") else ""
        nsfw = self.safety.is_nsfw(current)
        return {"result": None if nsfw else current,
                "message": BLOCKED_MESSAGE if nsfw else "ok",
                "detected": detected, "steps_run": [k for k, _ in jobs], "shares": shares,
                "warning": warning, "garments": [g for _, g in jobs],
                "masks": masks, "person": person,
                "seconds": round(time.perf_counter() - t0, 1),
                "peak_vram_gb": round(torch.cuda.max_memory_allocated() / 1024 ** 3, 2)}
