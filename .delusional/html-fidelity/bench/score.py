"""Score a bench run. Usage: python score.py <bench-out dir> [--files names.txt] [--csv out.csv]

Word position agreement (primary), in-page link accuracy, and two picture measures (MAE, block SSIM).
Fixed with the contract; do not change after approval.
"""
import argparse
import json
import os
import sys

import numpy as np
from PIL import Image

TOL_X = 8.0
TOL_Y = 12.0
TOL_Y_REL = 0.01
MAX_H = 20000


def near(ref_cx, ref_cy, app_cx, app_cy):
    return abs(app_cx - ref_cx) <= TOL_X and abs(app_cy - ref_cy) <= TOL_Y + TOL_Y_REL * ref_cy


def gray(path, h):
    if not os.path.exists(path):
        return np.full((h, 480), 255.0)
    im = np.asarray(Image.open(path).convert("L"), dtype=np.float64)[:h, :480]
    out = np.full((h, 480), 255.0)
    out[: im.shape[0], : im.shape[1]] = im
    return out


def pictures(d, name):
    ref_p, app_p = os.path.join(d, f"{name}-ref.png"), os.path.join(d, f"{name}-app.png")
    hs = [Image.open(p).size[1] for p in (ref_p, app_p) if os.path.exists(p)]
    h = min(MAX_H, max(hs or [1]))
    h -= h % 8
    a, b = gray(ref_p, h), gray(app_p, h)
    # 2x2 average (CSS px → half), then 8x8 blocks
    a = a.reshape(h // 2, 2, 240, 2).mean(axis=(1, 3))
    b = b.reshape(h // 2, 2, 240, 2).mean(axis=(1, 3))
    mae = float(np.abs(a - b).mean() / 255.0)
    hh = (a.shape[0] // 8) * 8
    A = a[:hh].reshape(hh // 8, 8, 30, 8).transpose(0, 2, 1, 3).reshape(-1, 64)
    B = b[:hh].reshape(hh // 8, 8, 30, 8).transpose(0, 2, 1, 3).reshape(-1, 64)
    c1, c2 = (0.01 * 255) ** 2, (0.03 * 255) ** 2
    ma, mb = A.mean(1), B.mean(1)
    va, vb = A.var(1), B.var(1)
    cov = ((A - ma[:, None]) * (B - mb[:, None])).mean(1)
    ssim = ((2 * ma * mb + c1) * (2 * cov + c2)) / ((ma ** 2 + mb ** 2 + c1) * (va + vb + c2))
    return mae, float(ssim.mean())


def score_file(d, name):
    with open(os.path.join(d, f"{name}.json"), encoding="utf-8") as f:
        r = json.load(f)
    ref, app = r.get("ref", {}), r.get("app", {})
    out = {"name": name, "ref_error": ref.get("error"), "app_error": app.get("error") if app else "missing"}
    words = ref.get("words", [])
    anchors = app.get("anchors") if app and "anchors" in app else None
    hit = total = 0
    if anchors is not None:
        for i, box in anchors:
            w = words[i]
            total += 1
            if box is not None and near(w[1] + w[3] / 2, w[2] + w[4] / 2, box[0] + box[2] / 2, box[1] + box[3] / 2):
                hit += 1
    out["anchors"], out["hit"] = total, hit
    out["word"] = hit / total if total else None
    links = ref.get("links", [])
    lhit = 0
    for k, target in (app.get("links", []) if app else []):
        t = links[k]["target"]
        if target is not None and abs(target - t) <= TOL_Y + TOL_Y_REL * t:
            lhit += 1
    out["links"], out["link_hit"] = len(links), lhit
    try:
        out["mae"], out["ssim"] = pictures(d, name)
    except Exception as e:  # noqa: BLE001
        out["mae"], out["ssim"] = 1.0, 0.0
        out["pic_error"] = str(e)
    out["refMs"], out["appMs"] = r.get("refMs"), r.get("appMs")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("dir")
    ap.add_argument("--files")
    ap.add_argument("--csv")
    a = ap.parse_args()
    names = sorted(f[:-5] for f in os.listdir(a.dir) if f.endswith(".json"))
    if a.files:
        keep = {l.strip() for l in open(a.files, encoding="utf-8") if l.strip()}
        names = [n for n in names if n in keep]
    rows = [score_file(a.dir, n) for n in names]
    # The reference itself failed (e.g. out of memory): nothing to compare with, left out and listed.
    broken = [r for r in rows if r["ref_error"]]
    rows = [r for r in rows if not r["ref_error"]]
    scored = [r for r in rows if r["word"] is not None or r["app_error"]]
    # A file the app fails to open scores 0 when the reference had words.
    word_scores = [r["word"] if r["word"] is not None else 0.0 for r in rows if r["anchors"] or r["app_error"]]
    links = sum(r["links"] for r in rows)
    link_hit = sum(r["link_hit"] for r in rows)
    print(f"{'name':34} {'word':>6} {'anch':>5} {'link':>7} {'mae':>6} {'ssim':>6}")
    for r in rows:
        w = "ERR" if r["app_error"] else ("-" if r["word"] is None else f"{r['word']:.3f}")
        print(f"{r['name'][:34]:34} {w:>6} {r['anchors']:>5} {r['link_hit']:>3}/{r['links']:<3} {r['mae']:.3f} {r['ssim']:.3f}")
    print()
    for r in broken:
        print(f"REFERENCE FAILED (left out): {r['name']}: {r['ref_error'][:100]}")
    print(f"files {len(rows)}  word(macro) {np.mean(word_scores):.4f}  link {link_hit}/{links} = {link_hit / links if links else float('nan'):.4f}"
          f"  mae {np.mean([r['mae'] for r in rows]):.4f}  ssim {np.mean([r['ssim'] for r in rows]):.4f}")
    if a.csv:
        import csv
        with open(a.csv, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
            w.writeheader()
            w.writerows(rows)


if __name__ == "__main__":
    sys.exit(main())
