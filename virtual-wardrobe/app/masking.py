"""Person check + try-on masks (white = area CatVTON may repaint).

Plan B (used now): SegFormer clothes parsing + MediaPipe Pose landmarks.
Plan A (later, inside WSL2): CatVTON's own AutoMasker (DensePose + SCHP). Both implement the same
interface, Masker.make_mask(person_image, garment_type) -> PIL "L" mask, so the rest of the app does
not change when plan A is added.

Mask rules (team requirements):
  upper   : whole torso + BOTH full arms down to the wrists (so long sleeves can be drawn) + neck /
            upper chest up to just below the chin (so V-necks and collars are drawn).
            Kept untouched: face, hair, hands, everything below the waist (pants/skirt/legs/shoes).
  lower   : waist to ankles including the whole legs. Kept: upper body (top, arms, hands) and feet.
  overall : union of upper and lower. Kept: face, hair, hands, feet.
"""
import numpy as np
import cv2
from PIL import Image

from segformer import label_mask

# MediaPipe Pose landmark indices (33-point model)
NOSE, MOUTH_L, MOUTH_R, L_SH, R_SH, L_EL, R_EL, L_WR, R_WR = 0, 9, 10, 11, 12, 13, 14, 15, 16
L_PINKY, R_PINKY, L_INDEX, R_INDEX, L_THUMB, R_THUMB = 17, 18, 19, 20, 21, 22
L_HIP, R_HIP, L_KNEE, R_KNEE, L_ANK, R_ANK = 23, 24, 25, 26, 27, 28

EDGE_SHARE = 0.03  # mask grows past the old garment's edge by 3% of image width (17 px at 576,
                   # 23 px at 768): a fixed 9 px let the old colour leak at collars, cuffs and hems
WRIST_KEEP = 0.12  # bare skin this far (x shoulder width) BEFORE the wrist is kept: watches, bracelets

MESSAGES = {
    "no_person": "No person found. Please use a front-facing photo of one person.",
    "many_people": "Please use a photo with only one person.",
    "back": "This looks like a photo from behind. Please use a front-facing photo.",
    "upper": "Please use a front-facing photo showing your upper body (shoulders down to the hips).",
    "lower": "Please use a front-facing photo showing your legs (hips down to the knees).",
}


def count_faces(labels, min_share=0.001, min_of_largest=0.2):
    """Number of separate SegFormer "Face" regions (= people). A region counts if it is bigger than
    0.1% of the image AND at least 20% of the largest one: SegFormer also calls bare skin such as a
    midriff "Face", and those patches are much smaller than a real face + neck.
    (MediaPipe face detection cannot be used: its graphs fail to parse with the protobuf version the
    shared system packages provide, and changing protobuf would affect the fabric-model TensorFlow.)"""
    n, _, stats, _ = cv2.connectedComponentsWithStats(label_mask(labels, "Face").astype(np.uint8))
    areas = stats[1:, cv2.CC_STAT_AREA]
    if len(areas) == 0:
        return 0
    return int(((areas >= min_share * labels.size) & (areas >= min_of_largest * areas.max())).sum())


class PersonAnalyzer:
    """MediaPipe Pose bundled inside the mediapipe package (offline): model_complexity=1 uses
    pose_landmark_full.tflite, which ships with the package (0 and 2 would download a model)."""

    def __init__(self, parser):
        import mediapipe as mp
        self.parser = parser
        self.pose = mp.solutions.pose.Pose(static_image_mode=True, model_complexity=1,
                                           enable_segmentation=False)

    def analyze(self, image, labels=None):
        """Returns (landmarks [33, 3] of x_px, y_px, visibility or None, face count, SegFormer labels)."""
        if labels is None:
            labels = self.parser.parse(image)
        n_faces = count_faces(labels)
        res = self.pose.process(np.array(image))
        if not res.pose_landmarks:
            return None, n_faces, labels
        w, h = image.size
        lm = np.array([[p.x * w, p.y * h, p.visibility] for p in res.pose_landmarks.landmark], np.float32)
        return lm, n_faces, labels


def check_person(lm, n_faces, garment_type):
    """Return None if the photo is usable for this garment type, else a user-facing message."""
    if lm is None or n_faces == 0:
        return MESSAGES["no_person"]
    if n_faces > 1:
        return MESSAGES["many_people"]
    # Front view: the person's LEFT shoulder (landmark 11) appears on the RIGHT of the image.
    # Measured: front photos +147..+355 px, a back photo -309 px. (Face/nose visibility does not work:
    # MediaPipe reports them as visible even from behind.)
    if lm[L_SH, 0] <= lm[R_SH, 0]:
        return MESSAGES["back"]
    visible = lambda *ids: all(lm[i, 2] >= 0.5 for i in ids)  # noqa: E731
    if garment_type in ("upper", "long") and not visible(L_SH, R_SH, L_HIP, R_HIP):
        return MESSAGES["upper"]
    if garment_type in ("lower", "overall") and not visible(L_HIP, R_HIP, L_KNEE, R_KNEE):
        return MESSAGES["lower"]
    return None


class Masker:
    """Interface shared by plan A and plan B."""

    def make_mask(self, person_image, garment_type):
        raise NotImplementedError


class PlanAMasker(Masker):
    """CatVTON AutoMasker (DensePose + SCHP). Needs detectron2: run inside WSL2. Not available yet."""

    def __init__(self, *args, **kwargs):
        raise NotImplementedError("Plan A (CatVTON AutoMasker) needs detectron2 (WSL2). Use PlanBMasker.")


class PlanBMasker(Masker):
    def __init__(self, parser, analyzer):
        self.parser, self.analyzer = parser, analyzer

    # ---- drawing helpers (all sizes relative to shoulder width, so they scale with the photo)
    @staticmethod
    def _limb(canvas, pts, thickness):
        pts = [tuple(int(v) for v in p) for p in pts]
        for a, b in zip(pts[:-1], pts[1:]):
            cv2.line(canvas, a, b, 1, int(thickness))
        for p in pts:
            cv2.circle(canvas, p, int(thickness / 2), 1, -1)

    @staticmethod
    def _poly(canvas, pts):
        cv2.fillPoly(canvas, [np.array(pts, np.int32)], 1)

    def _hands(self, lm, labels, sw):
        """Hands = SegFormer arm/skin pixels past a line WRIST_KEEP x shoulder width before the wrist
        (perpendicular to the forearm), within 0.6 x shoulder width of the wrist. Only bare skin counts,
        so an old long sleeve there is still repainted, but a bare wrist with a watch is kept.
        Legs or clothes next to the hand stay in the mask."""
        h, w = labels.shape
        skin = cv2.dilate(label_mask(labels, "Left-arm", "Right-arm").astype(np.uint8),
                          np.ones((7, 7), np.uint8)).astype(bool)
        yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
        hands = np.zeros((h, w), bool)
        for el, wr in [(L_EL, L_WR), (R_EL, R_WR)]:
            d = lm[wr, :2] - lm[el, :2]
            d /= np.linalg.norm(d) + 1e-6                      # forearm direction
            rx, ry = xx - lm[wr, 0], yy - lm[wr, 1]
            past_wrist = rx * d[0] + ry * d[1] > -WRIST_KEEP * sw
            hands |= past_wrist & (rx ** 2 + ry ** 2 < (0.6 * sw) ** 2) & skin
        return hands

    def masks(self, person_image, labels=None, lm=None):
        """All three masks (bool arrays) for one person photo, plus debug info."""
        if lm is None or labels is None:
            lm, _, labels = self.analyzer.analyze(person_image, labels)
        h, w = labels.shape
        P = lambda i: lm[i, :2]  # noqa: E731
        sw = float(np.linalg.norm(P(L_SH) - P(R_SH)))          # shoulder width in px
        mid_sh, mid_hip = (P(L_SH) + P(R_SH)) / 2, (P(L_HIP) + P(R_HIP)) / 2
        torso = float(mid_hip[1] - mid_sh[1])
        side = np.sign(P(L_SH)[0] - P(R_SH)[0]) or 1.0          # +1 if the person's left is on image right

        # Chin from landmarks (SegFormer's "Face" label also covers the neck): the chin is below the
        # mouth by about 1.3 x the nose-to-mouth distance.
        mouth_y = (P(MOUTH_L)[1] + P(MOUTH_R)[1]) / 2
        chin_y = mouth_y + 1.3 * (mouth_y - P(NOSE)[1])
        edge = max(9, int(EDGE_SHARE * w)) | 1
        face = label_mask(labels, "Face").copy()
        face[int(chin_y):] = False                            # neck is not protected, face is
        protect_head = cv2.dilate((face | label_mask(labels, "Hair", "Hat", "Sunglasses")).astype(np.uint8),
                                  np.ones((5, 5), np.uint8)).astype(bool)
        hands = self._hands(lm, labels, sw)

        # ---------------- UPPER
        up = np.zeros((h, w), np.uint8)
        for sh, el, wr in [(L_SH, L_EL, L_WR), (R_SH, R_EL, R_WR)]:
            self._limb(up, [P(sh), P(el), P(wr)], 0.38 * sw)    # full arm to the wrist, sleeve width
        out = lambda p, d: p + np.array([side * d, 0])          # noqa: E731  push outward (person's left)
        self._poly(up, [out(P(L_SH), 0.10 * sw) - [0, 0.05 * torso], out(P(R_SH), -0.10 * sw) - [0, 0.05 * torso],
                        out(P(R_HIP), -0.18 * sw), out(P(L_HIP), 0.18 * sw)])            # torso
        # neck / upper chest up to just below the chin
        top = chin_y + 0.03 * torso
        sh_left, sh_right = sorted([P(L_SH), P(R_SH)], key=lambda p: p[0])   # by image x
        self._poly(up, [[mid_sh[0] - 0.22 * sw, top], [mid_sh[0] + 0.22 * sw, top], sh_right, sh_left])
        up = up.astype(bool) | label_mask(labels, "Upper-clothes", "Left-arm", "Right-arm", "Scarf")
        dress_top = label_mask(labels, "Dress").copy()
        dress_top[int(mid_hip[1]):] = False
        up |= dress_top
        up = cv2.dilate(up.astype(np.uint8), np.ones((edge, edge), np.uint8)).astype(bool)
        below_waist = label_mask(labels, "Pants", "Skirt", "Belt", "Left-leg", "Right-leg",
                                 "Left-shoe", "Right-shoe")
        upper = up & ~below_waist & ~protect_head & ~hands
        # Every pixel of the OLD top is always repainted, even right next to the face or hands: a 1-2 px
        # rim of old colour left at a collar or cuff is continued by the model as coloured "piping".
        upper |= label_mask(labels, "Upper-clothes", "Scarf") & ~face

        # ---------------- LOWER
        lo = np.zeros((h, w), np.uint8)
        waist_y = mid_hip[1] - 0.12 * torso                   # waistband sits above the hip joints
        bottoms_y = np.where(label_mask(labels, "Pants", "Skirt", "Belt"))[0]
        if len(bottoms_y) and bottoms_y.min() > mid_sh[1] + 0.4 * torso:
            waist_y = min(waist_y, bottoms_y.min() - 0.02 * torso)   # include the whole waistband
        for hp, kn, an in [(L_HIP, L_KNEE, L_ANK), (R_HIP, R_KNEE, R_ANK)]:
            self._limb(lo, [P(hp), P(kn), P(an)], 0.45 * sw)
        self._poly(lo, [out(P(L_HIP), 0.22 * sw) * [1, 0] + [0, waist_y], out(P(R_HIP), -0.22 * sw) * [1, 0] + [0, waist_y],
                        out(P(R_HIP), -0.22 * sw), out(P(R_KNEE), -0.12 * sw), out(P(L_KNEE), 0.12 * sw),
                        out(P(L_HIP), 0.22 * sw)])                                       # pelvis + thighs
        lo = lo.astype(bool) | label_mask(labels, "Pants", "Skirt", "Belt", "Left-leg", "Right-leg")
        dress_bottom = label_mask(labels, "Dress").copy()
        dress_bottom[: int(waist_y)] = False
        lo |= dress_bottom
        lo = cv2.dilate(lo.astype(np.uint8), np.ones((edge, edge), np.uint8)).astype(bool)
        lo[: max(int(waist_y), 0)] = False
        ankle_y = int(max(P(L_ANK)[1], P(R_ANK)[1]) + 0.02 * h)
        feet = label_mask(labels, "Left-shoe", "Right-shoe")
        feet[ankle_y:] = True                                  # keep feet: nothing below the ankles
        keep_upper_body = label_mask(labels, "Upper-clothes", "Left-arm", "Right-arm") | hands
        lower = lo & ~feet & ~keep_upper_body & ~protect_head
        lower |= label_mask(labels, "Pants", "Skirt")                 # old bottoms: always repainted

        # ---------------- OVERALL
        overall = ((up | lo) & ~feet & ~protect_head & ~hands) | upper | lower
        return {"upper": upper, "lower": lower, "overall": overall}, labels, lm

    def make_mask(self, person_image, garment_type):
        masks, _, _ = self.masks(person_image)
        return Image.fromarray((masks[garment_type] * 255).astype(np.uint8))
