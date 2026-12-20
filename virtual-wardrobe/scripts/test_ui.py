"""Bare test page (no design): upload person + garment, see the result. Local only (127.0.0.1).
Nothing is saved to disk.

Run:  .venv\\Scripts\\python scripts\\test_ui.py      then open http://127.0.0.1:8000
"""
import base64
import faulthandler
import io
import sys
import threading
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "app"))

import uvicorn  # noqa: E402
from fastapi import FastAPI, File, Form, UploadFile  # noqa: E402
from fastapi.responses import HTMLResponse  # noqa: E402
from PIL import Image  # noqa: E402

from tryon import TryOnEngine  # noqa: E402

# Rare native crash (segfault) under investigation: write the stack trace (no images) to a log file.
_crash_log = open(Path(__file__).resolve().parent.parent / "outputs" / "crash_trace.log", "a")
faulthandler.enable(_crash_log)

print("Loading models (about 30 s)...")
engine = TryOnEngine()
lock = threading.Lock()          # one request at a time (one GPU)
app = FastAPI()

FORM = """<html><body>
<p><b>For good results:</b> use original photos (not screenshots), at least 768 px tall.
Person: one person, front-facing, upper body visible (legs to the knees for pants/dresses).
Garment: the whole garment, front side, laid flat or worn from the front (not folded or held in a hand).</p>
<form action="/run" method="post" enctype="multipart/form-data">
<p>Person photo: <input type="file" name="person" accept="image/*" required></p>
<p>Garment photo: <input type="file" name="garment" accept="image/*" required></p>
<p>Second garment (optional): <input type="file" name="garment2" accept="image/*"></p>
<p>Type: <select name="garment_type"><option>auto</option><option>upper</option>
<option>lower</option><option>overall</option></select>
Steps: <select name="steps"><option>30</option><option>20</option></select>
Size: <select name="size"><option>1024x768</option><option>768x576</option></select></p>
<p><button type="submit">Generate</button> (takes about 25-60 s)</p>
</form>"""


def b64(img):
    buf = io.BytesIO()
    img.save(buf, "PNG")
    return "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode()


def tag(img, width=300):
    return f'<img src="{b64(img)}" width="{width}">'


@app.get("/", response_class=HTMLResponse)
def index():
    return FORM + "</body></html>"


@app.post("/run", response_class=HTMLResponse)
def run(person: UploadFile = File(...), garment: UploadFile = File(...),
        garment2: UploadFile = File(None), garment_type: str = Form("auto"),
        steps: int = Form(20), size: str = Form("768x576")):
    p = Image.open(io.BytesIO(person.file.read()))
    g = Image.open(io.BytesIO(garment.file.read()))
    g2_bytes = garment2.file.read() if garment2 is not None else b""
    g2 = Image.open(io.BytesIO(g2_bytes)) if g2_bytes else None
    with lock:
        out = engine.run(p, g, garment_type=garment_type, steps=steps, size=size, garment2=g2)
    warn = f"<p style='color:red'><b>{out['warning']}</b></p>" if out.get("warning") else ""
    info = warn + (f"<p>message: <b>{out['message']}</b> | detected type: {out['detected']} | "
            f"passes: {out.get('steps_run')} | time: {out.get('seconds')} s | "
            f"peak VRAM: {out.get('peak_vram_gb')} GB | shares: {out.get('shares')}</p>")
    imgs = ""
    if "person" in out:
        imgs += tag(out["person"]) + "".join(tag(x) for x in out["garments"])   # cleaned garment(s)
        imgs += "".join(tag(m.convert("RGB")) for m in out["masks"])
    imgs += tag(out["result"], 450) if out.get("result") is not None else f"<h3>{out['message']}</h3>"
    note = "<p><i>AI-generated preview. Fit and size are approximate.</i></p>"
    return FORM + "<hr>" + info + "<p>person | garment as the model sees it (cleaned) | mask(s) | result</p>" + imgs + note + "</body></html>"


if __name__ == "__main__":
    print("Open http://127.0.0.1:8000")
    uvicorn.run(app, host="127.0.0.1", port=8000)
