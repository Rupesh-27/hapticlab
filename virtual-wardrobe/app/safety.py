"""NSFW safety checker, run on the CPU in float32 (uses no VRAM).

Same class and weights as Stable Diffusion's own checker (diffusers StableDiffusionSafetyChecker,
official stable-diffusion-v1-5/stable-diffusion-inpainting safety_checker/model.fp16.safetensors).

Why not inside CatVTONPipeline: the pipeline moves its checker to the GPU with the rest of the model
and swaps blocked images for a picture; it cannot run it on the CPU. So the pipeline is built with
skip_safety_check=True and this checker runs afterwards.

Why not from_pretrained: diffusers 0.31's checker class does not work with transformers 5.1's
from_pretrained (AttributeError: all_tied_weights_keys). So the class is built from its config and the
safetensors weights are loaded directly; every weight must match (only the position_ids index buffer
is allowed to be extra).
"""
from pathlib import Path

import numpy as np
import torch

BLOCKED_MESSAGE = "Result hidden by safety filter"


class CpuSafetyChecker:
    def __init__(self, base_dir):
        from diffusers.pipelines.stable_diffusion.safety_checker import StableDiffusionSafetyChecker
        from safetensors.torch import load_file
        from transformers import CLIPConfig, CLIPImageProcessor
        base_dir = Path(base_dir)
        self.model = StableDiffusionSafetyChecker(CLIPConfig.from_pretrained(base_dir / "safety_checker"))
        result = self.model.load_state_dict(load_file(base_dir / "safety_checker" / "model.safetensors"),
                                            strict=False)
        extra = [k for k in result.unexpected_keys if not k.endswith("position_ids")]
        if result.missing_keys or extra:
            raise RuntimeError(f"safety checker weights do not match: missing={result.missing_keys} "
                               f"unexpected={extra}")
        self.model = self.model.float().eval()                     # CPU, float32
        self.features = CLIPImageProcessor.from_pretrained(base_dir / "feature_extractor")

    @torch.no_grad()
    def is_nsfw(self, image):
        """PIL image -> True if the checker would block it."""
        arr = np.array(image.convert("RGB"))[None].astype(np.float32) / 255.0
        _, nsfw = self.model(images=arr, clip_input=self.features(image, return_tensors="pt").pixel_values)
        return bool(nsfw[0])
