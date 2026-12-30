#!/usr/bin/env python3
"""A long check of the code reader on the PC, beside the Blood tests: thousands of codes drawn by qrencode and zint,
turned, tilted, blurred, noised and shaded by ImageMagick, read by the Blood core and, to compare, by zbarimg.

    scanner/test/sweep.py [qr] [bars] [--zbar]

Needs qrencode, zint, magick and (for --zbar) zbarimg. Nothing of it ships in the app."""
import ctypes, multiprocessing, os, random, struct, subprocess, sys, tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
LIB = os.path.join(ROOT, 'out', 'libscanner-pc.so')

def build():
    core = os.path.join(ROOT, 'scanner', 'core')
    os.makedirs(os.path.join(ROOT, 'out'), exist_ok=True)
    env = dict(os.environ, BLOOD_CC=os.path.expanduser('~/Android/Sdk/ndk/30.0.16248370/toolchains/llvm/prebuilt/linux-x86_64/bin/clang'))
    subprocess.run([os.path.expanduser('~/.blood/toolchains/v0.0.26/blood'), 'build', 'scanner', '--emit', 'cdylib', '--opt', '3', '-o', LIB],
                   cwd=core, env=env, check=True, stdout=subprocess.DEVNULL)

lib = None
def call(op, data, cap=1 << 16):
    global lib
    if lib is None:
        lib = ctypes.CDLL(LIB)
        lib.bloody_call.argtypes = [ctypes.c_uint32, ctypes.c_char_p, ctypes.c_size_t, ctypes.c_void_p, ctypes.c_size_t]
        lib.bloody_call.restype = ctypes.c_int32
    out = ctypes.create_string_buffer(cap)
    n = lib.bloody_call(op, data, len(data), out, cap)
    return (n, out.raw[:n]) if n >= 0 else (n, b'')

def read_pgm(path):
    with open(path, 'rb') as f: data = f.read()
    parts, at = [], 0
    while len(parts) < 4:
        while data[at:at + 1].isspace(): at += 1
        if data[at:at + 1] == b'#':
            at = data.index(b'\n', at); continue
        end = at
        while not data[end:end + 1].isspace(): end += 1
        parts.append(data[at:end]); at = end
    w, h = int(parts[1]), int(parts[2])
    return w, h, data[at + 1:at + 1 + w * h]

def decode(path):
    w, h, px = read_pgm(path)
    n, out = call(4, struct.pack('<II', w, h) + px)
    if n < 0: return None
    fmt, version, level, mask = out[:4]
    at, text = 4, b''
    while at < len(out):
        eci, size = struct.unpack_from('<II', out, at); at += 8
        part = out[at:at + size]; at += size
        charset = {20: 'shift_jis', 26: 'utf-8', 3: 'latin-1'}.get(eci, 'utf-8')
        text += part.decode(charset, 'replace').encode()
    return fmt, version, level, mask, text

def magick(*args): subprocess.run(['magick', *args], check=True)

def distort(src, dst, kind, rnd):
    w, h = map(int, subprocess.check_output(['magick', 'identify', '-format', '%w %h', src]).split())
    pad = max(w, h) // 5
    base = [src, '-colorspace', 'Gray', '-bordercolor', 'white', '-border', str(pad)]
    W, H = w + 2 * pad, h + 2 * pad
    def tilt(most):
        pts = []
        for x, y in ((0, 0), (W, 0), (W, H), (0, H)):
            dx, dy = rnd.uniform(0, most) * W, rnd.uniform(0, most) * H
            pts.append(f'{x},{y} {x + (dx if x == 0 else -dx):.0f},{y + (dy if y == 0 else -dy):.0f}')
        return ['-virtual-pixel', 'white', '-distort', 'Perspective', ' '.join(pts)]
    ops = {
        'clean': [],
        'rotated': ['-background', 'white', '-rotate', f'{rnd.uniform(-180, 180):.1f}'],
        'tilted': tilt(0.10),
        'blurred': ['-blur', '0x1.2'],
        'noisy': ['-seed', str(rnd.randrange(1 << 30)), '-attenuate', '0.6', '+noise', 'Gaussian', '-colorspace', 'Gray'],
        'inverted': ['-negate'],
        'photo': tilt(0.05) + ['-background', 'white', '-rotate', f'{rnd.uniform(-25, 25):.1f}', '-blur', '0x0.8',
                  '+level', '12%,82%', '(', '+clone', '-sparse-color', 'Barycentric', '0,0 white %w,%h gray60', ')',
                  '-compose', 'multiply', '-composite', '-seed', str(rnd.randrange(1 << 30)), '-attenuate', '0.25', '+noise', 'Gaussian', '-colorspace', 'Gray'],
    }[kind]
    # A camera frame holds some 900 pixels a side: larger pictures are brought down as the app does.
    magick(*base, *ops, '-resize', '1000x1000>', '-depth', '8', dst)

KINDS = ['clean', 'rotated', 'tilted', 'blurred', 'noisy', 'inverted', 'photo']

def qr_text(rnd, version, level, mode):
    # About 70 % of what the version holds, by mode.
    bits = [19,34,55,80,108,136,156,194,232,274,324,370,428,461,523,589,647,721,795,861,932,1006,1094,1174,1276,1370,1468,1531,1631,1735,1843,1955,2071,2191,2306,2434,2566,2702,2812,2956][version - 1]
    room = bits * [1.0, 0.79, 0.55, 0.43]['LMQH'.index(level)]
    size = max(int(room * 0.7), 3)
    if mode == 'numeric': return ''.join(rnd.choice('0123456789') for _ in range(int(size * 2.2)))
    if mode == 'alnum': return ''.join(rnd.choice('0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:') for _ in range(int(size * 1.3))).strip() or 'A'
    if mode == 'kanji': return ''.join(rnd.choice('点茗漢字日本語亜唖娃阿哀愛挨') for _ in range(max(size // 3, 2)))
    if mode == 'utf8': return 'ñandú çãõ €: ' + ''.join(rnd.choice('abcdefgh éíóúñ€✓') for _ in range(size // 3))
    return ''.join(rnd.choice('abcdefghijklmnopqrstuvwxyzABCDEFG0123456789:/?&=._-') for _ in range(size))

def qr_case(job):
    index, version, level, mode, mask, kind, zbar = job
    rnd = random.Random(index)
    text = qr_text(rnd, version, level, mode)
    with tempfile.TemporaryDirectory() as tmp:
        png, pgm = os.path.join(tmp, 'a.png'), os.path.join(tmp, 'b.pgm')
        args = ['zint', '-b', 'QRCODE', f'--vers={version}', f'--secure={"LMQH".index(level) + 1}', f'--mask={mask}', '--scale=2', '--whitesp=4', '--vwhitesp=4', '-o', png]
        if mode == 'utf8': args.append('--eci=26')
        r = subprocess.run(args + ['-d', text], capture_output=True)
        if r.returncode:
            r = subprocess.run(['qrencode', '-v', str(version), '-l', level, '-s', '4', '-m', '4', '-o', png, text], capture_output=True)
            mask = None
            if r.returncode: return None
        distort(png, pgm, kind, rnd)
        got = decode(pgm)
        ok = got is not None and got[4] == text.encode()
        wrong = got is not None and not ok
        other = None
        if zbar:
            z = subprocess.run(['zbarimg', '-q', '--raw', '--nodbus', pgm], capture_output=True).stdout
            other = z.rstrip(b'\n') == text.encode()
        seen = None if got is None else (got[1], got[2], got[3])
    return (kind, version, level, mode, mask, ok, wrong, other, seen)

BARS = [('EANX', 1, 12), ('EANX', 2, 7), ('UPCA', 3, 11), ('CODE128', 4, None), ('CODE39', 5, None)]

def bar_case(job):
    index, which, kind, zbar = job
    rnd = random.Random(index)
    name, fmt, digits = BARS[which]
    if digits: text = ''.join(rnd.choice('0123456789') for _ in range(digits))
    elif name == 'CODE39': text = ''.join(rnd.choice('0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-.+/') for _ in range(rnd.randint(3, 12)))
    else: text = ''.join(rnd.choice('0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz -./:') for _ in range(rnd.randint(3, 16))).strip() or 'abc'
    if name == 'CODE128' and index % 3 == 0: text = ''.join(rnd.choice('0123456789') for _ in range(rnd.randint(4, 24)))
    if name == 'EANX' and fmt == 1: text = str(rnd.randint(1, 9)) + text[1:]
    with tempfile.TemporaryDirectory() as tmp:
        png, pgm = os.path.join(tmp, 'a.png'), os.path.join(tmp, 'b.pgm')
        subprocess.run(['zint', '-b', name, '--scale=2', '--notext', '--whitesp=12', '--vwhitesp=4', '-o', png, '-d', text], check=True, capture_output=True)
        if digits:
            total = sum(int(c) * (3 if i % 2 == 0 else 1) for i, c in enumerate(reversed(text)))
            text += str((10 - total % 10) % 10)
        distort(png, pgm, kind, rnd)
        got = decode(pgm)
        ok = got is not None and got[0] == fmt and got[4] == text.encode()
        wrong = got is not None and not ok
        other = None
        if zbar:
            z = subprocess.run(['zbarimg', '-q', '--raw', '--nodbus', pgm], capture_output=True).stdout
            other = text.encode() in z
    return (kind, name, ok, wrong, other)

def table(title, rows, zbar):
    print(f'\n{title}')
    total = [0, 0, 0, 0]
    for kind in KINDS:
        of = [r for r in rows if r[0] == kind]
        if not of: continue
        ok, wrong = sum(r[-4 if title.startswith('QR') else -3] for r in of), sum(r[-3 if title.startswith('QR') else -2] for r in of)
        line = f'  {kind:9} {ok:4}/{len(of):<4} {100 * ok / len(of):5.1f} %   wrong {wrong}'
        other = [r[-2 if title.startswith('QR') else -1] for r in of]
        if zbar: line += f'   zbar {100 * sum(other) / len(of):5.1f} %'
        print(line)
        total = [total[0] + ok, total[1] + len(of), total[2] + wrong, total[3] + (sum(other) if zbar else 0)]
    print(f'  {"all":9} {total[0]:4}/{total[1]:<4} {100 * total[0] / total[1]:5.1f} %   wrong {total[2]}' + (f'   zbar {100 * total[3] / total[1]:5.1f} %' if zbar else ''))

def main():
    build()
    zbar = '--zbar' in sys.argv
    which = [a for a in sys.argv[1:] if not a.startswith('-')] or ['qr', 'bars']
    with multiprocessing.Pool(6) as pool:
        if 'qr' in which:
            jobs, n = [], 0
            for kind in KINDS:
                for version in range(1, 41):
                    for level in 'LMQH':
                        mode = ['byte', 'numeric', 'alnum', 'utf8', 'byte', 'kanji'][n % 6]
                        jobs.append((n, version, level, mode, (n + version) % 8, kind, zbar))
                        n += 1
            rows = [r for r in pool.map(qr_case, jobs, chunksize=4) if r]
            table('QR, versions 1-40 x levels LMQH', rows, zbar)
            print('  versions never read:', sorted(set(range(1, 41)) - {r[8][0] for r in rows if r[5]}))
            print('  masks read:', sorted({r[8][2] for r in rows if r[5]}), ' levels read:', sorted({'LMQH'[r[8][1]] for r in rows if r[5]}))
            for mode in ['byte', 'numeric', 'alnum', 'utf8', 'kanji']:
                of = [r for r in rows if r[3] == mode]
                print(f'  {mode:8} {sum(r[5] for r in of)}/{len(of)}')
            for lo, hi in ((1, 6), (7, 14), (15, 26), (27, 40)):
                of = [r for r in rows if lo <= r[1] <= hi]
                print(f'  versions {lo}-{hi}: {100 * sum(r[5] for r in of) / len(of):.1f} %')
        if 'bars' in which:
            jobs = [(n * 7 + k * 100000, k, KINDS[n % 7], zbar) for k in range(len(BARS)) for n in range(140)]
            rows = pool.map(bar_case, jobs, chunksize=4)
            table('Barcodes', rows, zbar)
            for name, fmt, _ in BARS:
                of = [r for r in rows if r[1] == name and (fmt != 2 or True)]
                print(f'  {name:8} {sum(r[2] for r in of)}/{len(of)}  wrong {sum(r[3] for r in of)}')

if __name__ == '__main__': main()
