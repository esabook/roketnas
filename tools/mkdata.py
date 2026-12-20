"""Writes tools/www/200m.bin (200 MiB of random bytes) and 200m.fnv, its FNV-1a 64 hash in the
form fetch prints. Takes a minute or two: pure Python."""
import os

d = os.path.join(os.path.dirname(os.path.abspath(__file__)), "www")
os.makedirs(d, exist_ok=True)
h, P, M = 0xcbf29ce484222325, 0x100000001b3, (1 << 64) - 1
with open(os.path.join(d, "200m.bin"), "wb") as f:
    for _ in range(200):
        b = os.urandom(1 << 20)
        f.write(b)
        for x in b:
            h = ((h ^ x) * P) & M
open(os.path.join(d, "200m.fnv"), "w").write(f"0x{h:016x}\n")
