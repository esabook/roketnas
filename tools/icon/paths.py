"""Parse the sketch SVGs: each path with its matrix(s 0 0 s tx ty) baked in (absolute M/C/L/Z only)."""
import re

def tokens(d):
    return re.findall(r"[MCLZmclz]|-?\d*\.?\d+(?:e-?\d+)?", d)

def bake(d, s, tx, ty):
    out, nums, cmd = [], [], None
    def flush():
        if cmd is None: return
        pts = [float(n) for n in nums]
        xy = []
        for i in range(0, len(pts), 2):
            xy.append(f"{pts[i]*s+tx:.2f} {pts[i+1]*s+ty:.2f}")
        out.append(cmd + " " + " ".join(xy) if xy else cmd)
    for t in tokens(d):
        if t.isalpha():
            if t.islower(): raise ValueError("relative command " + t)
            flush(); cmd, nums = t, []
        else:
            nums.append(t)
    flush()
    return " ".join(out).replace("Z ", "Z ").strip()

def points(d):
    p = [float(n) for n in tokens(d) if not n.isalpha()]
    return list(zip(p[0::2], p[1::2]))

def load(path):
    svg = open(path).read()
    res = []
    for m in re.finditer(r'<path (?:transform="matrix\(([^)]*)\)" )?d="([^"]*)" fill="(#[0-9A-Fa-f]+)"', svg):
        mat, d, fill = m.groups()
        s, _, _, s2, tx, ty = map(float, mat.split()) if mat else (1, 0, 0, 1, 0, 0)
        assert s == s2
        res.append((bake(d, s, tx, ty), fill.upper()))
    return res

if __name__ == "__main__":
    import sys
    for d, f in load(sys.argv[1]):
        pts = points(d)
        xs, ys = [p[0] for p in pts], [p[1] for p in pts]
        print(f, f"x {min(xs):.1f}..{max(xs):.1f}  y {min(ys):.1f}..{max(ys):.1f}", d[:60])
