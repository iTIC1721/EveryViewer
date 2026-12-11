"""Stage the corpus into an iteration set and a held-out set (seed fixed, 25% of each group held out).

Usage: python make_split.py <synthetic dir> <corpus root> <out root>
Groups: synthetic (syn-), real web pages (web-), non-web documents (doc-), Office "save as HTML" (off-),
documents written by subagents (biz-/sci-/pub-). Files over 30 MB are left out (listed in excluded.txt).
Writes <out root>/iter/*.html, <out root>/holdout/*.html and the name lists next to this script's ../golden.
"""
import os
import random
import shutil
import sys

MAX = 30 * 1024 * 1024


def main(syn, root, out):
    groups = {
        "syn": [(os.path.join(syn, f), f) for f in sorted(os.listdir(syn))],
        "web": [(os.path.join(root, "real", f), "web-" + f) for f in sorted(os.listdir(os.path.join(root, "real")))],
        "doc": [(os.path.join(root, "docs", f), "doc-" + f) for f in sorted(os.listdir(os.path.join(root, "docs")))],
        "off": [(os.path.join(root, "office", f), "off-" + f) for f in sorted(os.listdir(os.path.join(root, "office"))) if f.endswith(".html")],
        "agent": [(os.path.join(root, "agent", f), f) for f in sorted(os.listdir(os.path.join(root, "agent")))],
    }
    rnd = random.Random(20261211)
    for d in ("iter", "holdout"):
        shutil.rmtree(os.path.join(out, d), ignore_errors=True)
        os.makedirs(os.path.join(out, d))
    lists = {"iter": [], "holdout": [], "excluded": []}
    # Samples the user gave: always in the iteration set, scored on their own too.
    user = os.path.join(root, "user")
    for f in sorted(os.listdir(user)) if os.path.isdir(user) else []:
        shutil.copyfile(os.path.join(user, f), os.path.join(out, "iter", f))
        lists["iter"].append(f[:-5])
    for g, files in groups.items():
        files = [(p, n) for p, n in files if n.endswith(".html")]
        ok = []
        for p, n in files:
            size = os.path.getsize(p)
            if size > MAX or size < 200:
                lists["excluded"].append(f"{n} {size}")
            else:
                ok.append((p, n))
        rnd.shuffle(ok)
        k = round(len(ok) * 0.25)
        for i, (p, n) in enumerate(ok):
            d = "holdout" if i < k else "iter"
            shutil.copyfile(p, os.path.join(out, d, n))
            lists[d].append(n[:-5])
    here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
    for name, items in lists.items():
        folder = os.path.join(here, "holdout" if name == "holdout" else "golden")
        os.makedirs(folder, exist_ok=True)
        with open(os.path.join(folder, f"{name}.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(sorted(items)) + "\n")
        print(name, len(items))


if __name__ == "__main__":
    main(*sys.argv[1:4])
