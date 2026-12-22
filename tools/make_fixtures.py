"""Test dosyalarını ve pyembroidery'den beklenen sonuçları üretir:  py -X utf8 tools/make_fixtures.py"""
import math, os, random, struct
import pyembroidery as pe
from pyembroidery.EmbCompress import compress, expand, Huffman, EmbCompress

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "test", "resources")
os.makedirs(OUT, exist_ok=True)
random.seed(750)

def pattern():
    p = pe.EmbPattern()
    for c, n in ((0xE53935, "Red"), (0x1E88E5, "Blue"), (0x43A047, "Green")):
        p.add_thread({"color": c, "description": n, "catalog_number": "1147", "brand": "Madeira"})
    p.add_stitch_absolute(pe.JUMP, 300, 0)
    for a in range(0, 361, 5):
        p.add_stitch_absolute(pe.STITCH, 300*math.cos(math.radians(a)), 300*math.sin(math.radians(a)))
    p.add_command(pe.TRIM); p.add_command(pe.COLOR_CHANGE)
    p.add_stitch_absolute(pe.JUMP, -200, -350)
    for i in range(60):
        p.add_stitch_absolute(pe.STITCH, -200 + i*4, -350 + (i % 2)*90)
    p.add_command(pe.TRIM); p.add_command(pe.COLOR_CHANGE)
    p.add_stitch_absolute(pe.JUMP, 500, 420)
    for i in range(40):
        p.add_stitch_absolute(pe.STITCH, 500 - i*7, 420 - (i*i) % 53)
    p.end()
    return p

def s8(v): return v & 0xFF
def steps():
    """(tür, dx, dy): bayt düzeyinde kurulan formatlar için ortak hareket listesi"""
    r = []
    for block in range(3):
        if block: r.append(("color", 0, 0))
        r += [("move", random.randint(-100, 100), random.randint(-100, 100)) for _ in range(3)]
        r += [("stitch", random.randint(-60, 60), random.randint(-60, 60)) for _ in range(80)]
    return r

def hus():
    cmd, xs, ys = bytearray(), bytearray(), bytearray()
    for k, x, y in steps():
        cmd.append({"stitch": 0x80, "move": 0x81, "color": 0x84}[k]); xs.append(s8(x)); ys.append(s8(y))
    cmd.append(0x90); xs.append(0); ys.append(0)
    a, b, c = (bytes(compress(v)) for v in (cmd, xs, ys))
    head = 42 + 6
    return struct.pack("<III4hIII8sH3H", 0x5BAFC800, len(cmd), 3, 0, 0, 0, 0, head, head+len(a), head+len(a)+len(b), b"", 0, 3, 13, 11) + a + b + c

def sew():
    d = bytearray(struct.pack("<H3H", 3, 10, 12, 6)).ljust(0x1D78, b"\0")
    for k, x, y in steps():
        d += {"stitch": bytes([s8(x), s8(-y)]), "move": bytes([0x80, 4, s8(x), s8(-y)]), "color": bytes([0x80, 1, 0, 0])}[k]
    return bytes(d + b"\x80\x10\0\0\x80\x20\0\0")

def pcs():
    st = steps(); x = y = 0
    d = bytearray([2, 3]) + struct.pack("<H", 3) + b"\xE5\x39\x35\0\x1E\x88\xE5\0\x43\xA0\x47\0" + struct.pack("<H", len(st))
    for k, dx, dy in st:
        x += dx; y += dy
        d += b"\0" + (x & 0xFFFFFF).to_bytes(3, "little") + b"\0" + (y & 0xFFFFFF).to_bytes(3, "little") + bytes([{"stitch": 0, "move": 4, "color": 1}[k]])
    return bytes(d)

def toyota():
    d = bytearray(b"\x8A\0\0")
    for k, x, y in steps():
        if k == "color": d += b"\x85\0\0"; continue
        d += bytes([(0x10 if k == "move" else 0) | (0x20 if x < 0 else 0) | (0x40 if y > 0 else 0), abs(y), abs(x)])
    return bytes(d + b"\x87\0\0")

def shv():
    d = bytearray(b"S" * 0x56) + b"\x04test" + bytes([4, 5]) + b"\0" * (4 + 12)
    body, counts, n = bytearray(), [], 0
    for k, x, y in steps():
        if k == "color": counts.append(n); n = 0; continue
        if k == "move": body += b"\x80\x01" + struct.pack(">hh", x*3, y*3) + b"\x80\x02"; n += 4
        else: body += bytes([s8(x), s8(y)]); n += 1
    counts.append(n)
    d += bytes([3]) + b"\0" * 18
    for i, c in enumerate(counts): d += struct.pack(">IB", c, (3, 7, 2)[i]) + b"\0" * 9
    return bytes(d[:-2] + body)

def expected(path, name):
    p = pe.read(path)
    ext = name.rsplit(".", 1)[1]
    ti, lines, px, py = 0, [], 0, 0
    for x, y, c in p.stitches:
        c &= pe.COMMAND_MASK
        if c == pe.COLOR_CHANGE: ti += 1
        elif c == pe.STITCH:
            # VP3'te referans, atlamaları da dikiş sayar: uzun hareketler karşılaştırılmaz
            if not (ext == "vp3" and (abs(x-px) > 127 or abs(y-py) > 127)):
                t = p.threadlist[ti].color & 0xFFFFFF if ti < len(p.threadlist) else -1
                lines.append(f"{x:.2f} {y:.2f} {t:x}")
        px, py = x, y
    return lines

files = {}
for ext in ("vp3", "dst", "exp", "jef", "pec", "xxx"): files[f"sample.{ext}"] = {}
for v in ("1", "6"): files[f"v{v}.pes"] = {"version": v}
for name, s in files.items(): pe.write(pattern(), os.path.join(OUT, name), s)
for name, fn in {"synthetic.hus": hus, "synthetic.sew": sew, "synthetic.pcs": pcs, "synthetic.10o": toyota, "synthetic.shv": shv}.items():
    open(os.path.join(OUT, name), "wb").write(fn()); files[name] = {}
for name in files:
    e = expected(os.path.join(OUT, name), name)
    open(os.path.join(OUT, name + ".txt"), "w", encoding="utf-8", newline="\n").write("\n".join(e))
    print(name, len(e), "dikiş")

# HUS açıcı: rastgele baytlar gerçek Huffman/geri başvuru yollarını çalıştırır; referansın çözebildikleri saklanır
Huffman_build = Huffman.build_table
def strict(self):
    w = max(self.lengths)
    if not 1 <= w <= 16 or sum(2.0**-l for l in self.lengths if l) != 1.0: raise ValueError
    Huffman_build(self)
Huffman.build_table = strict
def strict_decompress(data, n):
    """Referansın açma döngüsü; verinin öncesine başvuran (geçersiz) akışları reddeder."""
    e = EmbCompress(); e.input_data = data; e.block_elements = -1; out = []
    while len(out) < n:
        c = e.get_token()
        if c <= 255: out.append(c); continue
        if c == 510: break
        back = e.get_position() + 1
        if back > len(out): raise ValueError
        for _ in range(c - 253): out.append(out[-back])
    assert EmbCompress().decompress(data, n)[:n] == out[:n]
    return out[:n]
kept, tried = [], 0
def varlen(v): return format(v, "03b") if v < 7 else "111" + "1"*(v-7) + "0"
while len(kept) < 60 and tried < 20000:
    tried += 1
    # Geçerli tablolar: 4 uzunluk kodu (0=atla, 1=uzun atla, 2=daha uzun atla, 3.. = uzunluk-2)
    nd = 8; used = sorted(random.sample(range(256), 12)) + [256, 257, 258, 260]
    # 16 sembol, hepsi 4 bit: uzunluk kodu 4+2=6; atlamalar 0/1/2
    bits = format(random.randint(20, 60), "016b")
    lens = [3, 3, 3, 0, 0, 0, 3, 0]; lens = [2, 2, 2, 0, 0, 0, 2]
    bits += format(7, "05b") + "".join(varlen(v) for v in lens[:3]) + "11" + varlen(lens[6])
    code = {0: "00", 1: "01", 2: "10", 6: "11"}
    bits += format(261, "09b"); i = 0
    while i < 261:
        if i in used: bits += code[6]; i += 1; continue
        gap = next(u for u in used if u > i) - i
        if gap >= 20: g = min(gap, 531); bits += code[2] + format(g-20, "09b")
        elif gap >= 3: g = min(gap, 18); bits += code[1] + format(g-3, "04b")
        else: g = 1; bits += code[0]
        i += g
    bits += format(nd, "05b") + "".join(varlen(3) for _ in range(nd))
    bits += "".join(random.choice("01") for _ in range(900))
    data = bytes(int(bits[k:k+8].ljust(8, "0"), 2) for k in range(0, len(bits), 8))
    try:
        # Yalnız ilk blok: sonraki rastgele bloklar geçersiz olur
        n = 19
        out = strict_decompress(data, n)
        if len(out) == n: kept.append(data.hex() + " " + bytes(out).hex())
    except Exception: pass
open(os.path.join(OUT, "hus_streams.txt"), "w", newline="\n").write("\n".join(kept))
print("HUS akışı:", len(kept), "/", tried)
