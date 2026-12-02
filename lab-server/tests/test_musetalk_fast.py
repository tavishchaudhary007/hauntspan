"""Spec lab-call-speed SP-4 (task 4): MuseTalk's per-frame prep, batched, against verbatim copies of MuseTalk's own code (2536eaf).

No torch here: the network is a fake, and a small numpy shim stands in for the few torch calls of the VAE batching, so what is
tested is the logic (order, batching, masks, geometry), not the GPU. The GPU check is `CHECK = "fast_prep"` in cell 7d.
"""
import threading
import time

import cv2
import numpy as np
import pytest
from PIL import Image

import musetalk_fast as fast


# ---------------------------------------------------------------- verbatim reference (MuseTalk 2536eaf)

def ref_kernels(left_cheek_width=50, right_cheek_width=50):
    """FaceParsing.__init__: the dilation kernel, the cheek erosion kernel and the cheek mask."""
    cone_height, tail_height = 21, 12
    total_size = cone_height + tail_height
    kernel = np.zeros((total_size, total_size), dtype=np.uint8)
    center_x = total_size // 2
    for row in range(cone_height):
        if row < cone_height // 2:
            continue
        width = int(2 * (row - cone_height // 2) + 1)
        start = int(center_x - (width // 2))
        end = int(center_x + (width // 2) + 1)
        kernel[row, start:end] = 1
    base_width = int(kernel[cone_height - 1].sum())
    for row in range(cone_height, total_size):
        start = max(0, int(center_x - (base_width // 2)))
        end = min(total_size, int(center_x + (base_width // 2) + 1))
        kernel[row, start:end] = 1
    cheek_kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (35, 3))
    mask = np.zeros((512, 512), dtype=np.uint8)
    center = 512 // 2
    cv2.rectangle(mask, (0, 0), (center - left_cheek_width, 512), 255, -1)
    cv2.rectangle(mask, (center + right_cheek_width, 0), (512, 512), 255, -1)
    return kernel, cheek_kernel, mask


def ref_jaw(parsing, kernel, cheek_kernel, cheek_mask):
    """FaceParsing.__call__, mode == "jaw", on an int64 class map (as numpy's argmax gives)."""
    face_region = np.isin(parsing, [1]) * 255
    face_region = face_region.astype(np.uint8)
    original_dilated = cv2.dilate(face_region, kernel, iterations=1)
    eroded = cv2.erode(original_dilated, cheek_kernel, iterations=2)
    face_region = cv2.bitwise_and(eroded, cheek_mask)
    face_region = cv2.bitwise_or(face_region, cv2.bitwise_and(original_dilated, ~cheek_mask))
    parsing[(face_region == 255) & (~np.isin(parsing, [10]))] = 255
    parsing[np.isin(parsing, [11, 12, 13])] = 255
    parsing[np.where(parsing != 255)] = 0
    return Image.fromarray(parsing.astype(np.uint8))


def ref_get_crop_box(box, expand):
    x, y, x1, y1 = box
    x_c, y_c = (x + x1) // 2, (y + y1) // 2
    w, h = x1 - x, y1 - y
    s = int(max(w, h) // 2 * expand)
    return [x_c - s, y_c - s, x_c + s, y_c + s], s


def ref_face_seg(image, mode="raw", fp=None):
    seg_image = fp(image, mode=mode)
    seg_image = seg_image.resize(image.size)
    return seg_image


def ref_get_image_prepare_material(image, face_box, upper_boundary_ratio=0.5, expand=1.5, fp=None, mode="raw"):
    body = Image.fromarray(image[:, :, ::-1])
    x, y, x1, y1 = face_box
    crop_box, s = ref_get_crop_box(face_box, expand)
    x_s, y_s, x_e, y_e = crop_box
    face_large = body.crop(crop_box)
    ori_shape = face_large.size
    mask_image = ref_face_seg(face_large, mode=mode, fp=fp)
    mask_small = mask_image.crop((x - x_s, y - y_s, x1 - x_s, y1 - y_s))
    mask_image = Image.new('L', ori_shape, 0)
    mask_image.paste(mask_small, (x - x_s, y - y_s, x1 - x_s, y1 - y_s))
    width, height = mask_image.size
    top_boundary = int(height * upper_boundary_ratio)
    modified_mask_image = Image.new('L', ori_shape, 0)
    modified_mask_image.paste(mask_image.crop((0, top_boundary, width, height)), (0, top_boundary))
    blur_kernel_size = int(0.1 * ori_shape[0] // 2 * 2) + 1
    mask_array = cv2.GaussianBlur(np.array(modified_mask_image), (blur_kernel_size, blur_kernel_size), 0)
    return mask_array, crop_box


# ---------------------------------------------------------------- fakes

def fake_classes(img512: Image.Image) -> np.ndarray:
    """A deterministic 'network': 512x512 class map 0..18 from the picture (so classes 1, 10, 11, 12, 13 all occur)."""
    g = np.asarray(img512)[:, :, 1].astype(np.int64)
    return (g // 7 + np.arange(512)[None, :] // 40) % 19


def make_frames(n, h=480, w=480, seed=3):
    rng = np.random.default_rng(seed)
    return [rng.integers(0, 255, (h, w, 3), dtype=np.uint8) for _ in range(n)]


BOXES = [[150, 120, 330, 330], [152, 118, 332, 331], [90, 60, 300, 290], [150, 120, 330, 330], [200, 150, 380, 380]]


def test_chunks_cover_everything_in_order():
    assert list(fast.chunks(list(range(7)), 3)) == [[0, 1, 2], [3, 4, 5], [6]]
    assert list(fast.chunks([], 4)) == []
    assert list(fast.chunks([1, 2], 0)) == [[1], [2]]            # a bad size never loops forever


def test_the_jaw_postprocess_equals_musetalks_own_branch_on_random_class_maps():
    k = ref_kernels()
    rng = np.random.default_rng(1)
    for _ in range(4):
        parsing = rng.integers(0, 19, (512, 512)).astype(np.int64)
        want = ref_jaw(parsing.copy(), *k)
        got = fast.jaw_postprocess(parsing.astype(np.uint8), *k)          # the batched path hands over uint8 maps
        assert np.array_equal(np.array(want), np.array(got))


def test_parse_many_runs_the_network_in_batches_keeps_order_and_matches_one_at_a_time():
    k = ref_kernels()
    images = [Image.fromarray(f[:300, :300]) for f in make_frames(7)]
    seen = []

    def net_run(imgs):
        seen.append(len(imgs))
        return np.stack([fake_classes(i) for i in imgs]).astype(np.uint8)

    post = lambda m: fast.jaw_postprocess(m, *k)                           # noqa: E731
    got = fast.parse_many(images, net_run, post, batch=3)
    assert seen == [3, 3, 1]                                                # ceil(7 / 3) network calls
    for im, g in zip(images, got):                                          # FaceParsing.__call__ one at a time
        want = ref_jaw(fake_classes(im.resize((512, 512), Image.BILINEAR)), *k)
        assert np.array_equal(np.array(want), np.array(g))


def test_batched_masks_equal_musetalks_get_image_prepare_material_frame_by_frame():
    k = ref_kernels()
    frames = make_frames(len(BOXES))

    def ref_fp(image, mode="raw"):                                          # what FaceParsing(...)(image, mode) returns
        return ref_jaw(fake_classes(image.resize((512, 512), Image.BILINEAR)), *k)

    def net_run(imgs):
        return np.stack([fake_classes(i) for i in imgs]).astype(np.uint8)

    parse = lambda larges: fast.parse_many(larges, net_run, lambda m: fast.jaw_postprocess(m, *k), batch=2)   # noqa: E731
    got = fast.materials_batched(frames, BOXES, parse, 0.62)
    for frame, box, (mask, cbox) in zip(frames, BOXES, got):
        want_mask, want_box = ref_get_image_prepare_material(frame, box, upper_boundary_ratio=0.62, fp=ref_fp, mode="jaw")
        assert cbox == want_box
        assert np.array_equal(mask, want_mask)


def test_get_crop_box_is_musetalks():
    for b in BOXES:
        assert fast.get_crop_box(b, 1.5) == ref_get_crop_box(b, 1.5)


# ---------------------------------------------------------------- detection

def test_detection_keeps_frame_order_and_each_detector_is_used_by_one_thread_at_a_time():
    busy, overlaps = {}, []

    def make(i):
        def detect(frame):
            if busy.get(i):
                overlaps.append(i)
            busy[i] = True
            time.sleep(0.005)
            busy[i] = False
            return [int(frame), 0, 10, 10] if int(frame) % 5 else None      # no face on every 5th frame
        return detect

    frames = list(range(40))
    seq = fast.detect_boxes(frames, [make(0)])
    par = fast.detect_boxes(frames, [make(1), make(2), make(3), make(4)])
    assert par == seq and len(par) == 40 and par[3] == [3, 0, 10, 10]
    assert overlaps == []
    threads = set()
    fast.detect_boxes(frames, [lambda f, i=i: (threads.add(threading.current_thread().name), [0, 0, 1, 1])[1] for i in range(3)])
    assert len(threads) > 1                                                 # more than one thread did the work


def test_a_frame_with_no_face_keeps_the_last_box_and_no_face_at_all_is_an_error():
    with pytest.raises(ValueError):
        fast.carry_last([None, None])
    assert fast.carry_last([[1, 2, 3, 4], None]) == [[1, 2, 3, 4], [1, 2, 3, 4]]
    assert fast.carry_last([[1, 2, 3, 4], None, [5, 6, 7, 8], None]) == [[1, 2, 3, 4], [1, 2, 3, 4], [5, 6, 7, 8], [5, 6, 7, 8]]
    # a face missing on the first frames: MuseTalk's own code raises there too (no box yet)
    with pytest.raises(ValueError):
        fast.carry_last([None, [1, 2, 3, 4]])


# ---------------------------------------------------------------- VAE batching (a numpy shim for the torch calls)

class T(np.ndarray):
    def float(self):
        return self.astype(np.float32).view(T)

    def to(self, *a, **k):
        return self


class Torch:
    @staticmethod
    def from_numpy(a):
        return np.asarray(a).view(T)

    @staticmethod
    def cat(items, dim=0):
        return np.concatenate([np.asarray(i) for i in items], axis=dim).view(T)


class Vae:
    """Enough of MuseTalk's VAE: the mask, the normalisation, and an encoder that is a fixed function of each image."""

    def __init__(self, size=16):
        self._mask_tensor = np.zeros((size, size), np.float32)
        self._mask_tensor[:size // 2, :] = 1
        self.vae = type("V", (), {"device": "cpu", "dtype": "f"})()
        self.scaling_factor = 0.5

    def transform(self, x):
        return ((np.asarray(x) - 0.5) / 0.5).view(T)

    def encode_latents(self, image):
        a = np.asarray(image)                                   # N, 3, H, W
        pooled = a.reshape(a.shape[0], 3, 4, a.shape[2] // 4, 4, a.shape[3] // 4).mean(axis=(3, 5))      # N, 3, 4, 4
        return (self.scaling_factor * np.concatenate([pooled, pooled.sum(axis=1, keepdims=True)], axis=1)).view(T)   # N, 4, 4, 4

    def get_latents_for_unet(self, crop_bgr):
        """MuseTalk's vae.py: preprocess twice (masked, full), encode each, concatenate on the channel axis."""
        def pre(img, half_mask):
            rgb = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)
            x = np.asarray([rgb]) / 255.
            x = np.transpose(x, (3, 0, 1, 2))
            x = np.squeeze(x.astype(np.float32))
            if half_mask:
                x = x * (self._mask_tensor > 0.5)
            return self.transform(x)[None]
        masked = self.encode_latents(pre(crop_bgr, True))
        full = self.encode_latents(pre(crop_bgr, False))
        return np.concatenate([np.asarray(masked), np.asarray(full)], axis=1)


def test_batched_latents_equal_musetalks_one_frame_at_a_time_in_order():
    rng = np.random.default_rng(5)
    crops = [rng.integers(0, 255, (16, 16, 3), dtype=np.uint8) for _ in range(7)]
    vae = Vae(16)
    got = fast.latents_batched(vae, Torch, crops, batch=3)
    assert len(got) == 7 and all(g.shape == (1, 8, 4, 4) for g in got)
    for crop, g in zip(crops, got):
        assert np.allclose(np.asarray(g), vae.get_latents_for_unet(crop), atol=1e-6)


# ---------------------------------------------------------------- batch sizes (task 5)

class OutOfMemoryError(RuntimeError):
    """Named like torch.cuda.OutOfMemoryError: the code recognises it by name, so it needs no torch."""


def test_pick_batch_takes_the_largest_size_that_runs_and_fits_and_logs_what_it_tried():
    free = 4_000_000_000

    def try_batch(n):
        if n > 32:
            raise OutOfMemoryError("CUDA out of memory")
        return n * 50_000_000                 # 32 -> 1.6 GB peak, 24 -> 1.2 GB

    n, peak, tried = fast.pick_batch((64, 48, 32, 24, 16), try_batch, free)
    assert n == 32 and peak == 1_600_000_000
    assert tried == [(64, None, "oom"), (48, None, "oom"), (32, 1_600_000_000, "ok")]
    # it also has to leave room for a line rendering next to it: 60 % of the free memory, not all of it
    n, _, tried = fast.pick_batch((64, 48, 32, 24, 16), lambda n: n * 100_000_000, free)
    assert n == 24 and tried[0][2] == "too big" and tried[-1][2] == "ok"
    assert fast.pick_batch((16, 8), lambda n: 10 ** 12, free)[0] == 8          # nothing fits: the smallest
    with pytest.raises(ValueError):
        fast.pick_batch((16,), lambda n: (_ for _ in ()).throw(ValueError("a real bug is not hidden")), free)


def test_a_batch_that_runs_out_of_memory_is_split_in_halves_and_still_gives_every_frame():
    calls = []

    def run(a, b):
        calls.append((a, b))
        if b - a > 4:
            raise OutOfMemoryError("CUDA out of memory")
        return [f"frame{i}" for i in range(a, b)]

    out = fast.run_halving(16, run, lambda e: type(e).__name__ == "OutOfMemoryError")
    assert out == [f"frame{i}" for i in range(16)]                       # all frames, in order
    assert calls[0] == (0, 16) and (0, 8) in calls and (0, 4) in calls
    with pytest.raises(RuntimeError):                                    # anything else is not swallowed
        fast.run_halving(4, lambda a, b: (_ for _ in ()).throw(RuntimeError("boom")), lambda e: False)
    with pytest.raises(OutOfMemoryError):                                # one frame that still does not fit is an error
        fast.run_halving(3, lambda a, b: (_ for _ in ()).throw(OutOfMemoryError("x")), lambda e: True)
