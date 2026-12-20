# Virtual Try-On: Android (Kotlin) integration prompt

Give this whole file to the developer (or paste it into an AI coding assistant) to add the
"virtual wardrobe" try-on screen to the Texture Touch Android app.

---

## Context (read first)

- The try-on model does NOT run on the phone. It runs on a laptop with an NVIDIA GPU
  (the "try-on server"). The app uploads two photos over Wi-Fi / hotspot and gets one image back.
- The phone and the laptop must be on the **same Wi-Fi or the laptop's/phone's hotspot**.
- The server is plain **HTTP** on port **8000** (no HTTPS, no login). The laptop prints its address
  when it starts, e.g. `http://192.168.31.72:8000`. **The address changes per network**, so the app
  must let the user type/edit the server address (save it in SharedPreferences / DataStore).
- One try-on takes **about 25-35 s** (768x576, 20 steps) or **about 110 s** (1024x768, 30 steps).
  The server handles **one request at a time**; a second request waits in line.
- Nothing is stored on the server (photos stay in memory) unless the laptop owner enables it.

## API contract

### `GET /health`
Response 200:
```json
{"status": "ok", "busy": false, "gpu": "NVIDIA GeForce RTX 3050 6GB Laptop GPU"}
```
`status` is `"loading"` while models load (about 30 s after start). `busy` = a try-on is running.
Use this to show "Server connected / not reachable" in settings.

### `POST /tryon`  (multipart/form-data)
| Field | Type | Required | Values |
|---|---|---|---|
| `person` | file (JPEG/PNG) | yes | photo of ONE person, front-facing, upper body visible (legs to the knees for pants/dresses) |
| `garment` | file (JPEG/PNG) | yes | the WHOLE garment, front side, flat or worn from the front (not folded / held in hand) |
| `garment2` | file | no | second garment (e.g. pants + shirt); lower garment is applied first |
| `garment_type` | text | no | `auto` (default), `upper`, `lower`, `overall` (dress / full outfit) |
| `steps` | text | no | `20` (default, faster) or `30` (a bit sharper) |
| `size` | text | no | `768x576` (default) or `1024x768` (slower) |

Max 15 MB per photo. **Resize photos on the phone before upload** (longest side 1600 px, JPEG quality 90):
faster upload, same quality.

**Success** (HTTP 200):
```json
{
  "ok": true,
  "blocked": false,
  "message": "ok",
  "result_png_base64": "iVBORw0KGgo...",
  "detected_type": "upper",
  "passes": ["upper"],
  "seconds": 27.5,
  "peak_vram_gb": 2.9,
  "warning": null,
  "note": "AI-generated preview. Fit and size are approximate."
}
```
- Decode `result_png_base64` (Base64 -> bytes -> Bitmap). Image is 576x768 or 768x1024 (portrait).
- `warning` may be a string (e.g. garment looks folded/held in a hand): show it in orange/red above the result.
- **Always show `note`** under the result.

**Blocked by safety filter** (HTTP 200): `"blocked": true`, `"result_png_base64": null`.
Show the text **"Result hidden by safety filter"** instead of an image. Never show a black/empty image.

**Bad photo** (HTTP 422): `{"ok": false, "error_code": "bad_input", "message": "..."}`.
Show `message` to the user as-is (it is user-friendly), e.g.
- "No person found. Please use a front-facing photo of one person."
- "Please use a photo with only one person."
- "This looks like a photo from behind. Please use a front-facing photo."
- "Please use a front-facing photo showing your legs (hips down to the knees)."
- "Could not tell the garment type. Please choose it."  -> then show the type selector.

**Bad request** (HTTP 400): `{"ok": false, "error_code": "bad_image" | "bad_steps" | "bad_size" | "bad_garment_type", "message": "..."}`.

## What to build in the app

1. **Settings**: server address field (default `http://192.168.x.x:8000`), "Test connection" button -> `GET /health`.
2. **Try-on screen**:
   - pick/take **person photo**, pick/take **garment photo** (camera or gallery), optional second garment;
   - type selector: Auto / Top / Bottom / Dress (maps to `auto/upper/lower/overall`);
   - quality selector: Fast (`steps=20`) / Better (`steps=30`); keep `size=768x576` for the demo;
   - **Generate** button -> show a progress indicator with **elapsed seconds** ("Generating... 14 s");
     disable the button while running;
   - result: person photo and result **side by side** (tap to view full screen), `warning` if any,
     and the note "AI-generated preview. Fit and size are approximate.";
   - "Save to gallery" and "Share" buttons for the result (on the phone only).
3. **Tips card** before the first try-on: front-facing photo, good light, one person; garment photo
   of the whole garment (shop photo works best).
4. **Privacy line**: "Photos are sent to the try-on server on this network to create the preview and are not stored."

## Kotlin implementation notes

- HTTP client: OkHttp (or Retrofit + OkHttp) with `MultipartBody`. Field names exactly as above.
- **Timeouts**: connect 10 s, write 60 s, **read 240 s** (a 1024x768 request plus a queued request can take minutes).
- Run the request in a coroutine (`Dispatchers.IO`), cancel it if the user leaves the screen.
- **Cleartext HTTP must be allowed** for the LAN server (Android blocks `http://` by default):
  add `res/xml/network_security_config.xml` with
  `<base-config cleartextTrafficPermitted="true"/>` (demo build only) and reference it in the manifest
  (`android:networkSecurityConfig="@xml/network_security_config"`), plus the `INTERNET` permission.
- Decode: `Base64.decode(json.result_png_base64, Base64.DEFAULT)` -> `BitmapFactory.decodeByteArray`.
- Handle: no network / wrong address (show "Cannot reach the try-on server. Check the address and
  that the phone is on the same Wi-Fi."), HTTP 422 (show message), 400 (show message), 5xx (retry once).
- Rotate camera photos by their EXIF orientation before upload (or the server sees them sideways).

## Example request (for testing from a PC)
```
curl -X POST http://192.168.31.72:8000/tryon -F "person=@person.jpg" -F "garment=@shirt.jpg" -F steps=20
```

## How the laptop owner starts the server
```
cd D:\IQOO\virtual-wardrobe
run_server.bat
```
It prints the address(es) to use. If the phone cannot connect, allow Python in Windows Firewall
for Private networks. Only ONE model process may run on the laptop at a time (close test pages first).
A simple browser test page is at the server address itself (`http://<laptop-ip>:8000/`).
