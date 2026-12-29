#!/usr/bin/env python3
"""A long check of the paper finder on the PC: synthetic photos of a printed page on several tables, turned, tilted,
shaded, blurred and noised by ImageMagick, so that the true corners are known.

    scanner/test/corners.py [photos per table] [--keep DIR]"""
import multiprocessing, os, random, struct, subprocess, sys, tempfile, math
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.dont_write_bytecode = True
import sweep

W, H = 1200, 1600          # the photo
FONT = subprocess.check_output(['fc-match', '-f', '%{file}', 'sans']).decode()   # without one, magick writes nothing
WORDS = 'invoice total amount paid date number client address signature of the month services rendered thank you'.split()

def page(path, rnd):
    text = '\n'.join(' '.join(rnd.choice(WORDS) for _ in range(rnd.randint(3, 7))) for _ in range(22))
    boxed = ['-fill', 'none', '-stroke', 'gray30', '-strokewidth', '3', '-draw', 'rectangle 60,520 640,860'] if rnd.random() < 0.5 else []
    subprocess.run(['magick', '-size', '707x1000', 'xc:gray96', '-font', FONT, '-fill', 'gray15', '-pointsize', '28', '-annotate', '+60+90', text,
                    *boxed, '-depth', '8', path], check=True)

TABLES = {
    'dark': ['-size', f'{W}x{H}', 'xc:gray22', '-attenuate', '0.5', '+noise', 'Gaussian'],
    'wood': ['-size', f'{W}x{H // 12}', 'plasma:gray40-gray70', '-resize', f'{W}x{H}!', '-blur', '0x1'],
    'cloth': ['-size', f'{W}x{H}', 'plasma:fractal', '-blur', '0x3', '-level', '0,100%'],
    'light': ['-size', f'{W}x{H}', 'xc:gray74', '-attenuate', '0.3', '+noise', 'Gaussian'],
    'pale': ['-size', f'{W}x{H}', 'xc:gray87', '-attenuate', '0.2', '+noise', 'Gaussian'],
    # A desk with other things on it: a dark phone, a pen, another sheet partly under this one.
    'clutter': ['-size', f'{W}x{H}', 'xc:gray45', '-fill', 'gray15', '-draw', 'roundrectangle 40,60 300,520 30,30',
                '-fill', 'gray80', '-draw', 'polygon 700,1100 1200,1000 1200,1600 800,1600', '-stroke', 'gray10', '-strokewidth', '22', '-draw', 'line 80,1500 700,1380'],
}

def quad(rnd):
    cx, cy = W / 2 + rnd.uniform(-60, 60), H / 2 + rnd.uniform(-80, 80)
    half_w, half_h = rnd.uniform(300, 440), 0
    half_h = half_w * 1.414
    angle = math.radians(rnd.uniform(-35, 35))
    out = []
    for sx, sy in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
        x, y = sx * half_w + rnd.uniform(-60, 60), sy * half_h + rnd.uniform(-60, 60)
        out.append((min(max(cx + x * math.cos(angle) - y * math.sin(angle), 15), W - 15),
                    min(max(cy + x * math.sin(angle) + y * math.cos(angle), 15), H - 15)))
    return out

def case(job):
    index, table, keep = job
    rnd = random.Random(index)
    with tempfile.TemporaryDirectory() as tmp:
        p, bg, out, pgm = (os.path.join(tmp, n) for n in ('p.png', 'b.png', 'o.png', 'o.pgm'))
        page(p, rnd)
        q = quad(rnd)
        subprocess.run(['magick', '-seed', str(index), *TABLES[table], '-colorspace', 'Gray', '-depth', '8', bg], check=True)
        pts = ' '.join(f'{sx},{sy} {x:.1f},{y:.1f}' for (sx, sy), (x, y) in zip(((0, 0), (707, 0), (707, 1000), (0, 1000)), q))
        shadow = []
        if rnd.random() < 0.6:
            shadow = ['(', '-size', f'{W}x{H}', f'xc:white', '-fill', 'gray62', '-draw',
                      f'polygon 0,0 {rnd.randint(300, W)},0 {rnd.randint(0, 500)},{H} 0,{H}', '-blur', '0x30', ')', '-compose', 'multiply', '-composite']
        subprocess.run(['magick', bg, '(', p, '-alpha', 'set', '-virtual-pixel', 'transparent', '-set', 'option:distort:viewport', f'{W}x{H}+0+0',
                        '-distort', 'Perspective', pts, ')', '-compose', 'over', '-composite', *shadow, '-blur', '0x0.8',
                        '-seed', str(index), '-attenuate', '0.2', '+noise', 'Gaussian', '-colorspace', 'Gray', out], check=True)
        subprocess.run(['magick', out, '-resize', '500x500', '-depth', '8', pgm], check=True)
        w, h, px = sweep.read_pgm(pgm)
        n, ans = sweep.call(0, struct.pack('<II', w, h) + px)
        sure = struct.unpack_from('<I', ans)[0]
        got = [struct.unpack_from('<ff', ans, 4 + i * 8) for i in range(4)]
        want = [(x * w / W, y * h / H) for x, y in q]
        # The nearest rotation of the answer: which corner is first does not matter here.
        error = min(max(math.dist(got[(i + r) % 4], want[i]) for i in range(4)) for r in range(4)) / max(w, h) * 100
        if keep and (not sure or error > 2):
            subprocess.run(['magick', out, '-resize', '500x500', os.path.join(keep, f'{table}-{index}-{sure}.png')], check=True)
    return table, sure, error

def main():
    sweep.build()
    args = sys.argv[1:]
    keep = None
    if '--keep' in args:
        keep = args.pop(args.index('--keep') + 1); args.remove('--keep')
        os.makedirs(keep, exist_ok=True)
    each = int(args[0]) if args else 40
    jobs = [(t * 1000 + i, name, keep) for t, name in enumerate(TABLES) for i in range(each)]
    with multiprocessing.get_context('fork').Pool(6) as pool:
        rows = pool.map(case, jobs)
    print('table   found  within 1.5 %  wrong (sure but off by more than 4 %)  median error')
    for name in TABLES:
        of = [r for r in rows if r[0] == name]
        sure = [r for r in of if r[1]]
        errors = sorted(r[2] for r in sure)
        print(f'{name:7} {len(sure):3}/{len(of):<3} {sum(e < 1.5 for e in errors):6}        {sum(e > 4 for e in errors):6}'
              f'                          {errors[len(errors) // 2] if errors else 0:.2f} %')

if __name__ == '__main__': main()
