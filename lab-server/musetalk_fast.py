"""Spec lab-call-speed SP-4 (task 4): MuseTalk's per-frame prep, done in batches. Written against MuseTalk 2536eaf (pinned).

Every answer line has its own LivePortrait frames, so MuseTalk prepares each frame of each line: a face box (MediaPipe), a 256 px
crop encoded twice by the VAE (`VAE.get_latents_for_unet`: masked and full), and a face-parsing mask (BiSeNet on a 512 px crop,
then CPU mask work: `get_image_prepare_material`). Detection and parsing still run on every frame. What changes is how:
- detection: frames spread over several MediaPipe landmarkers in threads (each landmarker used by one thread at a time);
- VAE encode: the crops of a batch encoded together instead of two single-image encodes per frame;
- parsing: the BiSeNet network run on a batch of crops; the post-processing and mask building are MuseTalk's own steps, unchanged.
The network and the torch calls are passed in as functions, so the logic here is plain numpy, PIL and OpenCV and is tested on the PC
against a verbatim copy of MuseTalk's code. The results equal the per-frame path, up to float rounding between batch sizes (and the
VAE's sampling noise, which MuseTalk draws per call either way).
"""
from __future__ import annotations

import concurrent.futures as cf
import queue

import cv2
import numpy as np
from PIL import Image


def chunks(items, n: int):
    n = max(1, int(n))
    for i in range(0, len(items), n):
        yield items[i:i + n]


# ---------------------------------------------------------------- face detection

def detect_boxes(frames, detectors) -> list:
    """One box (or None when no face) per frame, in frame order. [detectors] are callables frame -> box|None, each owning its own
    landmarker; one thread uses a detector at a time. A single detector (or a single frame) runs in the calling thread."""
    if len(detectors) <= 1 or len(frames) < 2:
        return [detectors[0](f) for f in frames]
    free: "queue.Queue" = queue.Queue()
    for d in detectors:
        free.put(d)

    def one(frame):
        d = free.get()
        try:
            return d(frame)
        finally:
            free.put(d)

    with cf.ThreadPoolExecutor(len(detectors), thread_name_prefix="detect") as ex:
        return list(ex.map(one, frames))


def carry_last(boxes: list) -> list[list[int]]:
    """MuseTalk's rule in lipsync.py: a frame with no face keeps the last box; no box at all so far is an error."""
    out, last = [], None
    for b in boxes:
        if b is not None:
            last = b
        if last is None:
            raise ValueError("no face in the idle loop")
        out.append(list(last))
    return out


# ---------------------------------------------------------------- VAE latents

def latents_batched(vae, torch, crops_bgr, batch: int) -> list:
    """[VAE.get_latents_for_unet(c) for c in crops_bgr] with the VAE run on [batch] crops at a time: each result is the (1, 8, 32, 32)
    tensor of [masked latents, full latents] that MuseTalk builds, in the same order."""
    out = []
    mask = vae._mask_tensor > 0.5
    for ch in chunks(crops_bgr, batch):
        rgb = np.stack([cv2.cvtColor(c, cv2.COLOR_BGR2RGB) for c in ch]).astype(np.float64) / 255.
        x = torch.from_numpy(np.ascontiguousarray(rgb.transpose(0, 3, 1, 2))).float()      # N, 3, H, W
        both = torch.cat([vae.transform(x * mask), vae.transform(x)]).to(vae.vae.device)   # masked first, then full
        lat = vae.encode_latents(both)
        n = len(ch)
        out += [torch.cat([lat[i:i + 1], lat[n + i:n + i + 1]], dim=1) for i in range(n)]
    return out


def latent_means(vae, torch, crops_bgr, batch: int) -> list:
    """The deterministic part of the VAE encode (the mean of the latent distribution) of each crop, run [batch] at a time. Used by
    the self-check: batch 1 against a large batch must agree up to float rounding (the VAE's own sampling noise would hide it)."""
    out = []
    for ch in chunks(crops_bgr, batch):
        rgb = np.stack([cv2.cvtColor(c, cv2.COLOR_BGR2RGB) for c in ch]).astype(np.float64) / 255.
        x = torch.from_numpy(np.ascontiguousarray(rgb.transpose(0, 3, 1, 2))).float()
        with torch.no_grad():
            dist = vae.vae.encode(vae.transform(x).to(vae.vae.device).to(vae.vae.dtype)).latent_dist
        out += [(vae.scaling_factor * dist.mean[i:i + 1]).float() for i in range(len(ch))]
    return out


# ---------------------------------------------------------------- batch sizes

def pick_batch(candidates, try_batch, free_bytes: int, share: float = 0.6):
    """The largest of [candidates] (tried largest first) that runs and whose peak memory stays within [share] of [free_bytes].
    [try_batch](n) -> the peak bytes it used, or raises an out-of-memory error. Returns (n, peak, tried): tried is a list of
    (n, peak or None, "ok" | "too big" | "oom"). When none fits, the smallest candidate."""
    tried = []
    for n in sorted(candidates, reverse=True):
        try:
            peak = try_batch(n)
        except Exception as e:      # noqa: BLE001
            if type(e).__name__ == "OutOfMemoryError" or isinstance(e, MemoryError):
                tried.append((n, None, "oom"))
                continue
            raise
        if peak <= share * free_bytes:
            tried.append((n, peak, "ok"))
            return n, peak, tried
        tried.append((n, peak, "too big"))
    return min(candidates), None, tried


def run_halving(n_items: int, run, is_oom) -> list:
    """run(start, stop) -> a list of results for items start..stop. On an out-of-memory error (per [is_oom]) the slice is split in
    two and each half run again, down to one item: a batch that no longer fits still produces every frame."""
    def go(a: int, b: int) -> list:
        try:
            return list(run(a, b))
        except Exception as e:      # noqa: BLE001
            if not is_oom(e) or b - a <= 1:
                raise
            mid = (a + b) // 2
            return go(a, mid) + go(mid, b)
    return go(0, n_items)


# ---------------------------------------------------------------- face parsing and masks

def jaw_postprocess(parsing: np.ndarray, kernel, cheek_kernel, cheek_mask) -> Image.Image:
    """The mode="jaw" branch of MuseTalk's FaceParsing.__call__ on one class map (512x512), unchanged."""
    parsing = parsing.copy()
    face_region = (np.isin(parsing, [1]) * 255).astype(np.uint8)
    original_dilated = cv2.dilate(face_region, kernel, iterations=1)
    eroded = cv2.erode(original_dilated, cheek_kernel, iterations=2)
    face_region = cv2.bitwise_and(eroded, cheek_mask)
    face_region = cv2.bitwise_or(face_region, cv2.bitwise_and(original_dilated, ~cheek_mask))
    parsing[(face_region == 255) & (~np.isin(parsing, [10]))] = 255
    parsing[np.isin(parsing, [11, 12, 13])] = 255
    parsing[np.where(parsing != 255)] = 0
    return Image.fromarray(parsing.astype(np.uint8))


def parse_many(images, net_run, post, batch: int, size=(512, 512)) -> list:
    """[fp(image, mode) for image in images] with the network run [batch] images at a time. [net_run](list of PIL images, already
    resized) -> (N, 512, 512) class maps; [post](one class map) -> a PIL mask."""
    out = []
    for ch in chunks(images, batch):
        resized = [im.resize(size, Image.BILINEAR) for im in ch]
        maps = net_run(resized)
        out += [post(m) for m in maps]
    return out


def get_crop_box(box, expand):
    """MuseTalk's blending.get_crop_box."""
    x, y, x1, y1 = box
    x_c, y_c = (x + x1) // 2, (y + y1) // 2
    w, h = x1 - x, y1 - y
    s = int(max(w, h) // 2 * expand)
    return [x_c - s, y_c - s, x_c + s, y_c + s], s


def materials_batched(frames, boxes, parse, upper_boundary_ratio: float, expand: float = 1.5):
    """[get_image_prepare_material(f, b, upper_boundary_ratio, expand, fp, mode="jaw") for each frame] with the parsing done by
    [parse](list of PIL face crops) -> list of PIL masks (batched). Returns [(mask_array, crop_box), ...] like the original."""
    larges, cboxes = [], []
    for frame, box in zip(frames, boxes):
        cbox, _ = get_crop_box(box, expand)
        body = Image.fromarray(frame[:, :, ::-1])
        larges.append(body.crop(cbox))
        cboxes.append(cbox)
    segs = parse(larges)
    out = []
    for large, seg, box, cbox in zip(larges, segs, boxes, cboxes):
        x, y, x1, y1 = box
        x_s, y_s, _, _ = cbox
        ori_shape = large.size
        mask_image = seg.resize(large.size)                      # face_seg: back to the crop's size
        mask_small = mask_image.crop((x - x_s, y - y_s, x1 - x_s, y1 - y_s))
        mask_image = Image.new("L", ori_shape, 0)
        mask_image.paste(mask_small, (x - x_s, y - y_s, x1 - x_s, y1 - y_s))
        width, height = mask_image.size
        top_boundary = int(height * upper_boundary_ratio)
        modified = Image.new("L", ori_shape, 0)
        modified.paste(mask_image.crop((0, top_boundary, width, height)), (0, top_boundary))
        k = int(0.1 * ori_shape[0] // 2 * 2) + 1
        out.append((cv2.GaussianBlur(np.array(modified), (k, k), 0), cbox))
    return out
