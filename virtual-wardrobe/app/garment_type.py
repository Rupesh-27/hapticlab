"""Decide what kind of garment a garment photo shows, with the SegFormer clothes parser.

Counts garment pixels per label: Upper-clothes -> upper, Pants/Skirt -> lower, Dress -> overall.
SegFormer often mixes up "Upper-clothes" and "Dress" on flat product photos (a long knit vest looks
like a dress, a white dress like a top). When both are present (each >= 25%), the garment's shape
decides: height / width >= 1.35 -> dress (overall), else top (upper). The user can always override.
If BOTH upper and lower are large (a full outfit photo), the photo is split into two garments
(each region cropped by its bounding box and pasted on white): lower first, then upper.
"""
import cv2
import numpy as np
from PIL import Image

from segformer import label_mask

OUTFIT_SHARE = 0.25     # both upper and lower must be >= 25% of the garment pixels to split
DRESS_ASPECT = 1.35     # garment height / width at or above this -> dress
MIN_GARMENT_SHARE = 0.01  # less than 1% of the image recognised as clothing -> undecided


def fill_holes(region):
    """Close small gaps and fill every hole inside the garment outline. SegFormer leaves holes on
    patterned fabric; left white, the model copies them as white blobs onto the person."""
    m = cv2.morphologyEx(region.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((7, 7), np.uint8))
    contours, _ = cv2.findContours(m, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    filled = np.zeros_like(m)
    cv2.drawContours(filled, contours, -1, 1, thickness=-1)
    return filled.astype(bool)


def crop_region(image, region, pad=0.05):
    """Garment pixels of one region on a white background, cropped to its bounding box (+5%)."""
    region = fill_holes(region)
    ys, xs = np.where(region)
    h, w = region.shape
    py, px = int((ys.max() - ys.min()) * pad), int((xs.max() - xs.min()) * pad)
    y0, y1 = max(ys.min() - py, 0), min(ys.max() + py, h)
    x0, x1 = max(xs.min() - px, 0), min(xs.max() + px, w)
    arr = np.array(image).copy()
    arr[~region] = 255
    return Image.fromarray(arr[y0:y1, x0:x1])


HELD_WARNING = ("The garment looks folded or held in a hand. Results will be poor: use a photo of the "
                "whole garment laid flat or worn from the front.")


def detect_garment_type(parser, garment_image):
    """Returns (type, garments, shares). type: upper | lower | overall | outfit | unknown.
    garments: list of (type, image) to try on, in order. Every garment image is CLEANED: only the
    garment pixels (no hand, skin, person or background), cropped and placed on white, which is how
    CatVTON's training garments look."""
    labels = parser.parse(garment_image)
    upper = label_mask(labels, "Upper-clothes")
    lower = label_mask(labels, "Pants", "Skirt")
    dress = label_mask(labels, "Dress")
    counts = {"upper": int(upper.sum()), "lower": int(lower.sum()), "overall": int(dress.sum())}
    total = sum(counts.values())
    shares = {k: round(v / max(total, 1), 3) for k, v in counts.items()}
    shares["garment_pixels_of_image"] = round(total / labels.size, 3)
    # A hand / arm but no face in a garment photo = garment held in a hand (often folded)
    skin = label_mask(labels, "Left-arm", "Right-arm").sum() / labels.size
    shares["held_in_hand"] = bool(skin > 0.005 and label_mask(labels, "Face").sum() < 0.002 * labels.size)
    if total < MIN_GARMENT_SHARE * labels.size:
        return "unknown", [], shares
    if shares["upper"] >= OUTFIT_SHARE and shares["lower"] >= OUTFIT_SHARE:
        return "outfit", [("lower", crop_region(garment_image, lower)),
                          ("upper", crop_region(garment_image, upper))], shares
    if shares["upper"] >= 0.25 and shares["overall"] >= 0.25:
        ys, xs = np.where(upper | dress)
        aspect = (ys.max() - ys.min() + 1) / (xs.max() - xs.min() + 1)
        shares["aspect_h_w"] = round(float(aspect), 2)
        kind = "overall" if aspect >= DRESS_ASPECT else "upper"
        return kind, [(kind, crop_region(garment_image, upper | dress))], shares
    kind = max(counts, key=counts.get)
    return kind, [(kind, crop_region(garment_image, {"upper": upper | dress, "lower": lower,
                                                     "overall": upper | lower | dress}[kind]))], shares
