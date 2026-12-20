"""Virtual try-on API server for the Android app (runs on the laptop with the GPU).

Endpoints
  GET  /health   -> {"status": "ok", "gpu": ..., "busy": bool}
  POST /tryon    -> multipart form: person (file), garment (file), garment2 (file, optional),
                    garment_type (auto|upper|lower|overall, default auto), steps (20|30, default 20),
                    size (768x576|1024x768, default 768x576)
                    returns JSON (see API.md). The result image is a base64 PNG.
  GET  /         -> simple test page (static/index.html)

Models are loaded once. One request at a time (one GPU); a second request waits.
Photos are processed in memory and NOT saved, unless the server is started with --save-results.

Run:  run_server.bat      (or: .venv\\Scripts\\python app\\server.py [--port 8000] [--save-results])
"""
import argparse
import base64
import faulthandler
import io
import socket
import sys
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app"))

import torch  # noqa: E402
import uvicorn  # noqa: E402
from fastapi import FastAPI, File, Form, UploadFile  # noqa: E402
from fastapi.responses import FileResponse, JSONResponse  # noqa: E402
from PIL import Image, UnidentifiedImageError  # noqa: E402

from tryon import SIZES, TryOnEngine  # noqa: E402

NOTE = "AI-generated preview. Fit and size are approximate."
MAX_UPLOAD = 15 * 1024 * 1024          # 15 MB per photo

app = FastAPI(title="Texture Touch virtual try-on")
engine = None
lock = threading.Lock()
SAVE_RESULTS = False


def b64png(img):
    buf = io.BytesIO()
    img.save(buf, "PNG")
    return base64.b64encode(buf.getvalue()).decode()


def read_image(upload, field):
    """Uploaded file -> PIL image, or an error string."""
    data = upload.file.read(MAX_UPLOAD + 1)
    if len(data) > MAX_UPLOAD:
        return None, f"{field}: photo is larger than 15 MB"
    try:
        img = Image.open(io.BytesIO(data))
        img.load()
        return img, None
    except (UnidentifiedImageError, OSError):
        return None, f"{field}: not a readable image (use JPEG or PNG)"


def error(status, code, message):
    return JSONResponse(status_code=status, content={"ok": False, "error_code": code, "message": message})


@app.get("/health")
def health():
    return {"status": "ok" if engine else "loading", "busy": lock.locked(),
            "gpu": torch.cuda.get_device_name(0) if torch.cuda.is_available() else None}


@app.get("/")
def index():
    return FileResponse(ROOT / "app" / "static" / "index.html")


@app.post("/tryon")
def tryon(person: UploadFile = File(...), garment: UploadFile = File(...),
          garment2: UploadFile = File(None), garment_type: str = Form("auto"),
          steps: int = Form(20), size: str = Form("768x576")):
    if garment_type not in ("auto", "upper", "lower", "overall"):
        return error(400, "bad_garment_type", "garment_type must be auto, upper, lower or overall")
    if steps not in (20, 30):
        return error(400, "bad_steps", "steps must be 20 or 30")
    if size not in SIZES:
        return error(400, "bad_size", f"size must be one of {list(SIZES)}")
    p, err = read_image(person, "person")
    if err:
        return error(400, "bad_image", err)
    g, err = read_image(garment, "garment")
    if err:
        return error(400, "bad_image", err)
    g2 = None
    if garment2 is not None and garment2.filename:
        g2, err = read_image(garment2, "garment2")
        if err:
            return error(400, "bad_image", err)

    with lock:                                                # one GPU job at a time
        out = engine.run(p, g, garment_type=garment_type, steps=steps, size=size, garment2=g2)

    meta = {"detected_type": out.get("detected"), "passes": out.get("steps_run"),
            "seconds": out.get("seconds"), "peak_vram_gb": out.get("peak_vram_gb"),
            "warning": out.get("warning") or None, "note": NOTE}
    if out.get("result") is None and "person" not in out:
        # rejected before generation (person check / unknown garment type)
        return JSONResponse(status_code=422, content={"ok": False, "error_code": "bad_input",
                                                      "message": out["message"], **meta})
    if out.get("result") is None:                             # blocked by the safety filter
        return {"ok": True, "blocked": True, "message": out["message"], "result_png_base64": None, **meta}
    if SAVE_RESULTS:
        d = ROOT / "outputs" / "server"
        d.mkdir(parents=True, exist_ok=True)
        out["result"].save(d / f"result_{int(time.time())}.png")
    return {"ok": True, "blocked": False, "message": "ok", "result_png_base64": b64png(out["result"]), **meta}


def lan_ips():
    ips = set()
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ips.add(info[4][0])
    except socket.gaierror:
        pass
    return sorted(ip for ip in ips if not ip.startswith("127."))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8000)
    ap.add_argument("--save-results", action="store_true", help="save result images to outputs/server")
    a = ap.parse_args()
    SAVE_RESULTS = a.save_results
    (ROOT / "outputs").mkdir(exist_ok=True)
    faulthandler.enable(open(ROOT / "outputs" / "crash_trace.log", "a"))   # stack trace only, no images
    print("Loading models (about 30 s)...")
    engine = TryOnEngine()
    print("\nServer ready. From a phone on the same Wi-Fi / hotspot open one of:")
    for ip in lan_ips():
        print(f"    http://{ip}:{a.port}")
    print("If the phone cannot connect: allow Python through Windows Firewall (Private networks),\n"
          "or run once as admin:  netsh advfirewall firewall add rule name=\"VTON 8000\" dir=in "
          f"action=allow protocol=TCP localport={a.port} profile=private\n")
    uvicorn.run(app, host="0.0.0.0", port=a.port)
