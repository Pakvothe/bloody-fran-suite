#!/usr/bin/env python3
"""Writes every app's icon from the shapes below: the Android vectors and the SVGs of the READMEs.
Near black with a red glow; the figure in red (M) and one detail in white (K). H is a mark cut into the figure.
Canvas of 108, visible part 72, figure within 31..77."""
import os
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def rect(x, y, w, h, r): return f'M{x+r},{y}h{w-2*r:g}a{r},{r} 0,0 1,{r} {r}v{h-2*r:g}a{r},{r} 0,0 1,-{r} {r}h-{w-2*r:g}a{r},{r} 0,0 1,-{r} -{r}v-{h-2*r:g}a{r},{r} 0,0 1,{r} -{r}Z'
def disc(x, y, r): return f'M{x-r},{y}a{r},{r} 0,1 1,{2*r} 0a{r},{r} 0,1 1,-{2*r} 0Z'
ICONS = {
    'launcher': [
        ('M', 'M50.6,33.3a5,5 0,0 1,6.8 0L74,48.5a6,6 0,0 1,2 4.5V70a6,6 0,0 1,-6 6H38a6,6 0,0 1,-6 -6V53a6,6 0,0 1,2 -4.5Z', 0),
        ('K', 'M46,76V63a8,8 0,0 1,16 0V76Z', 0),
    ],
    'phone': [
        ('M', 'M37.5,34h6.2a4,4 0,0 1,3.8 2.7l2.7,7.8a4,4 0,0 1,-1,4.2l-3.7,3.6a33,33 0,0 0,13.2 13.2l3.6,-3.7a4,4 0,0 1,4.2 -1l7.8,2.7a4,4 0,0 1,2.7 3.8v6.2a4.5,4.5 0,0 1,-4.7 4.5C50,77 31.5,58.5 33,38.7A4.5,4.5 0,0 1,37.5 34Z', 0),
        ('K', 'M58,43a8,8 0,0 1,7.5 7.5M58,33.5a17.5,17.5 0,0 1,17 17', 5),
    ],
    'messages': [
        ('M', 'M38,33H62a7,7 0,0 1,7 7V52a7,7 0,0 1,-7 7H47l-9,8a1.5,1.5 0,0 1,-2.5 -1V58.7A7,7 0,0 1,31 52V40a7,7 0,0 1,7 -7Z', 0),
        ('K', 'M57,49H71a6,6 0,0 1,6 6V65a6,6 0,0 1,-4 5.7V76a1.5,1.5 0,0 1,-2.5 1L64,71H57a6,6 0,0 1,-6 -6V55a6,6 0,0 1,6 -6Z', 0),
    ],
    'mail': [
        ('M', rect(30.5, 37, 47, 35, 7), 0),
        ('K', 'M38.5,45.5L51.6,55.6a4,4 0,0 0,4.8 0L69.5,45.5', 5.5),
    ],
    'calendar': [
        ('M', rect(32, 35, 44, 41, 8), 0),
        ('K', 'M32,48V43a8,8 0,0 1,8 -8H68a8,8 0,0 1,8 8V48Z', 0),
        ('M', 'M43,31V38M65,31V38', 5),
        ('K', disc(64, 64, 6), 0),
    ],
    'gallery': [
        ('K', disc(63, 43, 9), 0),
        ('M', 'M30,72.5L44.5,50a4,4 0,0 1,6.8 0L58,60.5l3.5,-4.7a4,4 0,0 1,6.5 0L78,72a3,3 0,0 1,-2.5 4.6H32.5A3,3 0,0 1,30 72.5Z', 0),
    ],
    'notes': [
        ('M', 'M41,32H61L73,44V69a7,7 0,0 1,-7 7H41a7,7 0,0 1,-7 -7V39a7,7 0,0 1,7 -7Z', 0),
        ('K', 'M61,32L73,44H64a3,3 0,0 1,-3 -3Z', 0),
        ('K', 'M43,60l6,6L63,53', 5.5),
    ],
    'alarm': [
        ('M', 'M35,41l7,-7M73,41l-7,-7', 6.5),
        ('M', disc(54, 57, 20), 0),
        ('K', 'M54,46V57l7.5,5', 5.5),
    ],
    'files': [
        ('K', 'M31,41a6,6 0,0 1,6 -6H46a6,6 0,0 1,4.5 2L53,40H71a6,6 0,0 1,6 6V50H31Z', 0),
        ('M', 'M31,49a4,4 0,0 1,4 -4H73a4,4 0,0 1,4 4V69a6,6 0,0 1,-6 6H37a6,6 0,0 1,-6 -6Z', 0),
    ],
    'reader': [
        ('M', 'M52,41C46,36.5 39,35.5 33.5,36A3,3 0,0 0,31 39V67a3,3 0,0 0,3.2 3C40,69.6 46.5,70.7 52,75Z', 0),
        ('M', 'M56,41C62,36.5 69,35.5 74.5,36A3,3 0,0 1,77 39V67a3,3 0,0 1,-3.2 3C68,69.6 61.5,70.7 56,75Z', 0),
        ('K', 'M63,37.3q3.5,-1 7,-1.3V56l-3.5,-3.5L63,56Z', 0),
    ],
    'weather': [
        ('M', 'M41,61a11.5,11.5 0,0 1,-1.5 -22.9a16,16 0,0 1,30.6 2.2a10.5,10.5 0,0 1,-2.1 20.7Z', 0),
        ('K', 'M43,68l-2.5,6M55.5,68l-2.5,6M68,68l-2.5,6', 5.5),
    ],
    'recorder': [
        ('M', rect(44, 30, 20, 33, 10), 0),
        ('M', 'M36,52a18,18 0,0 0,36 0M54,70V76M45,76H63', 5.5),
        ('K', 'M48,42H55M48,50H55', 3.6),
    ],
    'music': [
        ('M', 'M45.5,66V39.5l26,-5.5V61', 6),
        ('M', disc(39.5, 66.5, 8.5), 0),
        ('K', disc(65.5, 61.5, 8.5), 0),
    ],
    'scanner': [
        ('M', 'M33,43V39a6,6 0,0 1,6 -6H43M65,33H69a6,6 0,0 1,6 6V43M75,65V69a6,6 0,0 1,-6 6H65M43,75H39a6,6 0,0 1,-6 -6V65', 6.5),
        ('M', rect(43, 42, 22, 24, 4), 0),
        ('K', 'M34,54H74', 5),
    ],
    'calculator': [
        ('M', rect(32, 32, 20.5, 20.5, 6), 0),
        ('M', rect(55.5, 32, 20.5, 20.5, 6), 0),
        ('M', rect(32, 55.5, 20.5, 20.5, 6), 0),
        ('K', rect(55.5, 55.5, 20.5, 20.5, 6), 0),
        ('H', 'M42.25,37.8V46.8M37.75,42.3H46.75M61.25,42.3H70.25M38.8,62.3l7,7M45.8,62.3l-7,7', 3.6),
        ('M', 'M61.25,63H70.25M61.25,68.7H70.25', 3.6),
    ],
}
RED = ('#FF6470', '#B3141F')   # top left to bottom right, across the whole figure
CUT = '#2A0A0E'
A = 'xmlns:android="http://schemas.android.com/apk/res/android"'
HEAD = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Written by tools/icons.py -->\n'
VEC = f'<vector {A} xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp"\n    android:viewportWidth="108" android:viewportHeight="108">\n'

def android(shapes, mono):
    out = HEAD + (VEC.replace(' xmlns:aapt="http://schemas.android.com/aapt"', '') if mono else VEC)
    marks = any(role == 'H' for role, _, _ in shapes)   # with marks cut in, those are the details
    for role, d, w in shapes:
        kind = 'stroke' if w else 'fill'
        at = f'android:pathData="{d}"' + (f' android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"' if w else '')
        faint = f' android:{kind}Alpha="0.5"'
        if mono:   # only opacity counts: the figure at half, its details whole
            out += f'    <path android:{kind}Color="#FFFFFF"{faint if (not w if marks else role == "M") else ""} {at} />\n'
        elif role == 'M':
            out += (f'    <path {at}>\n        <aapt:attr name="android:{kind}Color">\n            <gradient android:type="linear" android:startX="40" android:startY="31"'
                    f' android:endX="62" android:endY="78" android:startColor="{RED[0]}" android:endColor="{RED[1]}" />\n        </aapt:attr>\n    </path>\n')
        else:
            out += f'    <path android:{kind}Color="{"#FFFFFF" if role == "K" else CUT}" {at} />\n'
    return out + '</vector>\n'

def svg(shapes):
    out = ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72"><defs><linearGradient id="r" gradientUnits="userSpaceOnUse" x1="40" y1="31" x2="62" y2="78">'
           f'<stop stop-color="{RED[0]}"/><stop offset="1" stop-color="{RED[1]}"/></linearGradient><radialGradient id="b" gradientUnits="userSpaceOnUse" cx="54" cy="93.6" r="65">'
           '<stop stop-color="#4A0F16"/><stop offset="1" stop-color="#0D0B0D"/></radialGradient></defs><rect x="18" y="18" width="72" height="72" rx="20" fill="url(#b)"/>')
    for role, d, w in shapes:
        c = {'M': 'url(#r)', 'K': '#FFF', 'H': CUT}[role]
        out += f'<path d="{d}" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"/>' if w else f'<path d="{d}" fill="{c}"/>'
    return out + '</svg>\n'

def write(path, text):
    with open(os.path.join(ROOT, path), 'w') as f: f.write(text)

write('common/res/drawable/icon_bg.xml', HEAD + VEC + """    <path android:pathData="M0,0h108v108h-108Z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="54" android:centerY="93.6" android:gradientRadius="65"
                android:startColor="#4A0F16" android:endColor="#0D0B0D" />
        </aapt:attr>
    </path>
</vector>
""")
for app, shapes in ICONS.items():
    write(f'{app}/res/drawable/icon_fg.xml', android(shapes, False))
    write(f'{app}/res/drawable/icon_mono.xml', android(shapes, True))
    write(f'{app}/res/mipmap-anydpi-v26/icon.xml', HEAD + f"""<adaptive-icon {A}>
    <background android:drawable="@drawable/icon_bg" />
    <foreground android:drawable="@drawable/icon_fg" />
    <monochrome android:drawable="@drawable/icon_mono" />
</adaptive-icon>
""")
    write(f'docs/icons/{app}.svg', svg(shapes))
