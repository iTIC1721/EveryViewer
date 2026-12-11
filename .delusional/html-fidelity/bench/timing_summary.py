"""Medians of bench/timing.sh results: python timing_summary.py <result dir>"""
import statistics, sys, collections, os
d = sys.argv[1]
rows = collections.defaultdict(list)
for line in open(os.path.join(d, "timing.txt"), encoding="utf-8"):
    mode, engine, name, ms, heap = line.split()
    rows[(mode, engine, name)].append(int(ms))
print(f"{'mode':5} {'file':28} {'old median (min-max)':>22} {'web median (min-max)':>22}")
for mode in ("warm", "cold"):
    for name in sorted({k[2] for k in rows if k[0] == mode}):
        cells = []
        for engine in ("old", "web"):
            v = rows.get((mode, engine, name), [])
            cells.append(f"{statistics.median(v):.0f} ({min(v)}-{max(v)}) n={len(v)}" if v else "-")
        print(f"{mode:5} {name:28} {cells[0]:>22} {cells[1]:>22}")
for engine in ("old", "web"):
    path = os.path.join(d, f"memory-{engine}.txt")
    if not os.path.exists(path):
        continue
    mem = [tuple(map(int, l.split())) for l in open(path) if l.strip()]
    if mem:
        print(f"memory {engine}: max PSS KB app {max(m[0] for m in mem)}, WebView page processes {max(m[1] for m in mem)}, app+pages {max(a + b for a, b in mem)} ({len(mem)} samples)")
