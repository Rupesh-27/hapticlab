# Texture Touch: Offline Virtual Try-On Demo (virtual wardrobe)

Team NOEMA. A laptop-hosted, fully offline virtual try-on: a photo of a person + a photo of a garment
-> the person wearing that exact garment. Runs on a Windows laptop with an RTX 3050 (6 GB); a phone on
the same Wi-Fi/hotspot opens the web page. No training: pretrained weights only.

Status: working end to end: garment type detection, person checks, plan-B masks, two-garment flow,
paste-back, safety filter, JSON API server for the Android app (`app/server.py`) and a phone test page.

![Results from the local pipeline (RTX 3050, 768x576, 20 steps)](docs/results.png)

*Person and garment photos: CatVTON demo examples. Results: our pipeline, run offline on the laptop GPU.*

## Run
```
python -m venv .venv --system-site-packages
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\python scripts\download_weights.py      # about 3 GB, once
run_server.bat                                          # API + test page on http://<laptop-ip>:8000
```

## Measured so far (RTX 3050 Laptop 6 GB, 768x576, guidance 2.5, seed 42, offline)
| Run | Time per image | Peak VRAM (`torch.cuda.max_memory_allocated`) |
| --- | --- | --- |
| bf16, 30 steps, old base (booksforcharlie, fp32 .bin UNet) | 31.5 s | 2.79 GB |
| fp16, 30 steps, old base | 32.1 s | 2.79 GB |
| bf16, 30 steps, official safetensors base | 33.6 s | 2.79 GB |
| bf16, 20 steps, official safetensors base | 22.7 s | 2.79 GB |
| Full engine (masks + try-on + paste-back + CPU safety), 768x576, 20 steps | 27.5 s | 2.90 GB |
| Full engine, 1024x768, 30 steps | 109-111 s | 3.68 GB |

- Model load: 5-13 s (first load after boot is slower); peak VRAM after load 1.96 GB. No memory savers needed.
- bf16 and fp16 gave practically identical images; bf16 is used (CatVTON's default).
- Old vs new base model: mean pixel difference 0.45/255, 0.1% of pixels differ by more than 20 -> no visible change.
- CPU safety checker: 13.6 s to load once, about 0.5 s per image, no VRAM.
- SegFormer runs on the GPU in the engine: on the CPU it crashed (segfault in a oneDNN convolution) on the
  request after a 1024x768 run. On the GPU, 4 mixed-size runs in a row passed.
- Known: the SD safety checker gave a false positive on a normal checked-shirt result (score 0.0055 over
  its limit of 0).
- After CatVTON, the original pixels are pasted back outside the (blurred) mask, so face, skin,
  tattoos, watches and background stay exactly as in the photo instead of being re-drawn by the VAE.

## Setup decisions
- Native Windows (no WSL2). PyTorch 2.5.1 + CUDA 12.1 runs on the GPU natively.
- Masks: plan B (SegFormer clothes parser + MediaPipe Pose). Plan A (CatVTON's AutoMasker:
  DensePose + SCHP) needs detectron2, which is not buildable here; the code keeps a masker interface so
  plan A can be added later inside WSL2 (`python scripts/download_weights.py --plan-a` fetches its weights).
- `.venv` (Python 3.10) uses the system site packages (reuses the CUDA PyTorch) with `numpy<2` pinned
  inside the venv, as CatVTON requires. The system Python (used by fabric-model) keeps numpy 2.
- Base model: the official `stable-diffusion-v1-5/stable-diffusion-inpainting`, **safetensors only**
  (`unet/diffusion_pytorch_model.fp16.safetensors`, `safety_checker/model.fp16.safetensors`, plus the
  same scheduler and feature extractor), linked by `download_weights.py` into `weights/base_sd15_inpaint`
  and passed as `base_ckpt`. CatVTON's code is unchanged. Why: the app.py default
  (`booksforcharlie/stable-diffusion-inpainting`) ships pickle `.bin` files. A pickle can run code when
  loaded, and transformers 5.1 refuses to load them with torch < 2.6 (CVE-2025-32434), so the safety
  checker could not load. The old files were deleted.
- Safety checker: kept, but run on the **CPU in float32** (`app/safety.py`). The CatVTON pipeline cannot
  run it on the CPU itself (it moves it to the GPU and replaces blocked images with a picture), so the
  pipeline uses `skip_safety_check=True` and our checker runs afterwards with the same class and weights.
  Blocked results show "Result hidden by safety filter". It is built from its config and the weights
  are loaded directly, because diffusers 0.31's checker class fails in transformers 5.1's `from_pretrained`.
- People count: MediaPipe face detection cannot load (its graphs fail to parse with the protobuf in the
  shared system packages; changing protobuf could break fabric-model's TensorFlow). Separate
  SegFormer "Face" regions are counted instead. MediaPipe Pose works and is used.
- Weights live in `weights/hf_home` (Hugging Face cache inside the project); runtime sets
  `HF_HUB_OFFLINE=1` and `TRANSFORMERS_OFFLINE=1`.

## Sources and licences (hackathon demo only, NOT for commercial use)
| Part | Source | Licence |
| --- | --- | --- |
| CatVTON code | Hugging Face Space `zhengchong/CatVTON`, commit `24a6952918a8c6168b89ae32ad61e7e447e3987b` (in `third_party/CatVTON`). Note: the original GitHub repo `Zheng-Chong/CatVTON` no longer holds the code (renamed `CatVTON-Page`, README only). | CC BY-NC-SA 4.0 |
| CatVTON weights | `zhengchong/CatVTON`, folder `mix-48k-1024/attention` | CC BY-NC-SA 4.0 |
| Base model | `stable-diffusion-v1-5/stable-diffusion-inpainting` (official, fp16 safetensors): scheduler, unet, feature_extractor, safety_checker. Replaces app.py's `booksforcharlie` pickle mirror (see above). | CreativeML OpenRAIL-M |
| VAE | `stabilityai/sd-vae-ft-mse` (hard-coded in CatVTON's pipeline.py) | MIT |
| Clothes parser | `mattmdjaga/segformer_b2_clothes`. Note: the model card says `license: other` and links NVIDIA's SegFormer licence (non-commercial / research), not MIT. | NVIDIA SegFormer licence (non-commercial) |
| Pose | MediaPipe Pose | Apache 2.0 |

Both non-commercial licences (CatVTON, SegFormer) are fine for the hackathon demo only.
