"""SegFormer clothes parser (mattmdjaga/segformer_b2_clothes), shared by garment-type detection and
the plan-B masker. Label ids checked against the model's config.json (id2label)."""
import numpy as np
import torch

MODEL_ID = "mattmdjaga/segformer_b2_clothes"
LABELS = {"Background": 0, "Hat": 1, "Hair": 2, "Sunglasses": 3, "Upper-clothes": 4, "Skirt": 5,
          "Pants": 6, "Dress": 7, "Belt": 8, "Left-shoe": 9, "Right-shoe": 10, "Face": 11,
          "Left-leg": 12, "Right-leg": 13, "Left-arm": 14, "Right-arm": 15, "Bag": 16, "Scarf": 17}


class ClothesParser:
    def __init__(self, device="cpu"):
        from transformers import SegformerForSemanticSegmentation, SegformerImageProcessor
        self.device = device
        self.processor = SegformerImageProcessor.from_pretrained(MODEL_ID)
        self.model = SegformerForSemanticSegmentation.from_pretrained(MODEL_ID).to(device).eval()
        id2label = {int(k): v for k, v in self.model.config.id2label.items()}
        assert all(id2label[i] == name for name, i in LABELS.items()), "label ids differ from config.json"

    @torch.no_grad()
    def parse(self, image):
        """PIL RGB image -> label map (H, W) of int ids, same size as the image."""
        inputs = self.processor(images=image, return_tensors="pt").to(self.device)
        logits = self.model(**inputs).logits
        logits = torch.nn.functional.interpolate(logits, size=image.size[::-1], mode="bilinear",
                                                 align_corners=False)
        return logits.argmax(1)[0].cpu().numpy().astype(np.uint8)


def label_mask(labels, *names):
    """Boolean mask of all pixels with any of the given label names."""
    return np.isin(labels, [LABELS[n] for n in names])
