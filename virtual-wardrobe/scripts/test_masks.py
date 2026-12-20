"""Step 5 check: person check + plan-B masks (upper / lower / overall) drawn over test photos, and
garment-type detection on garment photos. No try-on here.

Usage: .venv\\Scripts\\python scripts/test_masks.py
"""
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATVTON = ROOT / "third_party" / "CatVTON"
os.environ["HF_HOME"] = str(ROOT / "weights" / "hf_home")
os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["TRANSFORMERS_OFFLINE"] = "1"
sys.path.insert(0, str(ROOT / "app"))
sys.path.insert(1, str(CATVTON))

import numpy as np  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

from garment_type import detect_garment_type  # noqa: E402
from masking import PersonAnalyzer, PlanBMasker, check_person  # noqa: E402
from segformer import ClothesParser  # noqa: E402
from utils import resize_and_crop  # noqa: E402  (CatVTON utils.py: same resize as the try-on)

EX = CATVTON / "resource/demo/example"
PEOPLE = [EX / "person/men/model_5.png", EX / "person/women/049713_0.jpg", EX / "person/women/1-model_3.png"]
NOT_A_PERSON = EX / "condition/upper/21514384_52353349_1000.jpg"
SIZE = (576, 768)   # width x height used for try-on


def overlay(img, mask, colour=(255, 0, 0)):
    arr = np.array(img).astype(np.float32)
    arr[mask] = arr[mask] * 0.45 + np.array(colour) * 0.55
    return Image.fromarray(arr.astype(np.uint8))


def main():
    parser = ClothesParser()
    analyzer = PersonAnalyzer(parser)
    masker = PlanBMasker(parser, analyzer)
    out = ROOT / "outputs" / "masks"
    out.mkdir(parents=True, exist_ok=True)
    w, h = SIZE
    rows = []
    for path in PEOPLE + [NOT_A_PERSON]:
        person = resize_and_crop(Image.open(path).convert("RGB"), SIZE)
        lm, n_faces, labels = analyzer.analyze(person)
        checks = {t: check_person(lm, n_faces, t) for t in ["upper", "lower", "overall"]}
        print(f"\n{path.name}: faces={n_faces}, pose={'yes' if lm is not None else 'no'}")
        for t, msg in checks.items():
            print(f"   {t:8s} {'OK' if msg is None else 'REJECT: ' + msg}")
        tiles = [person]
        if lm is not None:
            masks, _, _ = masker.masks(person, labels=labels, lm=lm)
            for t in ["upper", "lower", "overall"]:
                tile = overlay(person, masks[t])
                if checks[t]:
                    ImageDraw.Draw(tile).rectangle([0, 0, w, 22], fill="black")
                    ImageDraw.Draw(tile).text((4, 5), "person check would REJECT this type", fill="yellow")
                tiles.append(tile)
        rows.append((path.name, tiles))
    grid = Image.new("RGB", (4 * (w + 10), len(rows) * (h + 30)), "white")
    d = ImageDraw.Draw(grid)
    for r, (name, tiles) in enumerate(rows):
        d.text((5, r * (h + 30) + 8), f"{name}      columns: photo | UPPER mask | LOWER mask | OVERALL mask (red)",
               fill="black")
        for c, t in enumerate(tiles):
            grid.paste(t, (c * (w + 10), r * (h + 30) + 28))
    grid.save(out / "masks_grid.png")
    print("\nsaved", out / "masks_grid.png")

    print("\nGarment type detection:")
    for folder in ["condition/upper", "condition/overall", "condition/person"]:
        for p in sorted((EX / folder).glob("*.jpg")):
            kind, garments, shares = detect_garment_type(parser, Image.open(p).convert("RGB"))
            print(f"   {folder:18s} {p.name[:28]:30s} -> {kind:8s} {shares}"
                  + (f"  split into {[g for g, _ in garments]}" if kind == "outfit" else ""))
            if kind == "outfit":
                for g, im in garments:
                    im.save(out / f"outfit_split_{p.stem[:12]}_{g}.png")


if __name__ == "__main__":
    main()
