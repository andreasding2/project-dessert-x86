#!/usr/bin/env python3
"""make_assets.py OUT.h: the pictures and glyphs dessert-splash draws (tools/bootsplash/dessert_splash.c), as a C header.

Rendered with cairo through ctypes (libcairo2 and the DejaVu Sans font, no Python modules), at three scales so the screen looks the
same on 1080p, 1440p-ish and 4K panels. Nothing generated is committed: tools/build_splash.sh runs this, then compiles.
The picture is the Toolbox's icon in its dark colours (updater-app/res: ic_launcher_foreground, values-night/ic_launcher_colors), and the
desserts behind the screen are the Toolbox's dark pattern (tools/ToolboxBackground.java). DejaVu Sans's licence
(Bitstream Vera / public domain changes) allows embedding its glyphs."""
import ctypes, ctypes.util, math, os, struct, sys, zlib

cairo = ctypes.CDLL(ctypes.util.find_library('cairo') or 'libcairo.so.2')
P, D, I = ctypes.c_void_p, ctypes.c_double, ctypes.c_int
for name, res, args in [
    ('cairo_image_surface_create', P, [I, I, I]), ('cairo_create', P, [P]), ('cairo_destroy', None, [P]),
    ('cairo_surface_destroy', None, [P]), ('cairo_surface_flush', None, [P]), ('cairo_image_surface_get_data', P, [P]),
    ('cairo_image_surface_get_stride', I, [P]), ('cairo_select_font_face', None, [P, ctypes.c_char_p, I, I]),
    ('cairo_set_font_size', None, [P, D]), ('cairo_text_extents', None, [P, ctypes.c_char_p, P]),
    ('cairo_font_extents', None, [P, P]), ('cairo_move_to', None, [P, D, D]), ('cairo_line_to', None, [P, D, D]),
    ('cairo_curve_to', None, [P, D, D, D, D, D, D]), ('cairo_close_path', None, [P]), ('cairo_new_path', None, [P]),
    ('cairo_show_text', None, [P, ctypes.c_char_p]), ('cairo_set_source_rgba', None, [P, D, D, D, D]),
    ('cairo_fill', None, [P]), ('cairo_fill_preserve', None, [P]), ('cairo_stroke', None, [P]),
    ('cairo_set_line_width', None, [P, D]), ('cairo_set_line_cap', None, [P, I]), ('cairo_set_line_join', None, [P, I]),
    ('cairo_arc', None, [P, D, D, D, D, D]), ('cairo_translate', None, [P, D, D]), ('cairo_scale', None, [P, D, D]),
    ('cairo_font_options_create', P, []), ('cairo_font_options_set_antialias', None, [P, I]),
    ('cairo_font_options_set_hint_style', None, [P, I]), ('cairo_font_options_set_hint_metrics', None, [P, I]),
    ('cairo_set_font_options', None, [P, P])]:
    f = getattr(cairo, name); f.restype = res; f.argtypes = args

ARGB32, A8 = 0, 2
FAMILY = b'DejaVu Sans'
SCALES = (1.0, 1.5, 2.0)
# font slots (dessert_splash.c F_*): base pixel size at scale 1, weight (0 normal, 1 bold)
FONTS = ((28, 0), (14, 0), (13, 0), (11, 0))
CHARS = [chr(c) for c in range(32, 127)]

def hexrgb(h, a=1.0):
    return (int(h[1:3], 16) / 255, int(h[3:5], 16) / 255, int(h[5:7], 16) / 255, a)

def surface(fmt, w, h):
    s = cairo.cairo_image_surface_create(fmt, w, h)
    return s, cairo.cairo_create(s)

def pixels(s, w, h, fmt):
    cairo.cairo_surface_flush(s)
    data, stride = cairo.cairo_image_surface_get_data(s), cairo.cairo_image_surface_get_stride(s)
    raw = ctypes.string_at(data, stride * h)
    if fmt == A8:
        return b''.join(raw[y * stride:y * stride + w] for y in range(h))
    out = []
    for y in range(h):
        row = raw[y * stride:y * stride + w * 4]
        out += [int.from_bytes(row[x * 4:x * 4 + 4], 'little') for x in range(w)]
    return out   # premultiplied 0xAARRGGBB

class TE(ctypes.Structure):
    _fields_ = [(n, D) for n in ('x_bearing', 'y_bearing', 'width', 'height', 'x_advance', 'y_advance')]
class FE(ctypes.Structure):
    _fields_ = [(n, D) for n in ('ascent', 'descent', 'height', 'max_x_advance', 'max_y_advance')]

def font_setup(cr, px, weight, family=FAMILY):
    cairo.cairo_select_font_face(cr, family, 0, weight)
    cairo.cairo_set_font_size(cr, px)
    o = cairo.cairo_font_options_create()
    cairo.cairo_font_options_set_antialias(o, 2)      # gray
    cairo.cairo_font_options_set_hint_style(o, 2)     # slight
    cairo.cairo_font_options_set_hint_metrics(o, 2)   # off: fractional advances
    cairo.cairo_set_font_options(cr, o)

def render_font(px, weight, pool, family=FAMILY):
    s, cr = surface(A8, 4, 4); font_setup(cr, px, weight, family)
    fe = FE(); cairo.cairo_font_extents(cr, ctypes.byref(fe))
    cairo.cairo_destroy(cr); cairo.cairo_surface_destroy(s)
    glyphs = []
    for ch in CHARS:
        s, cr = surface(A8, 4, 4); font_setup(cr, px, weight, family)
        te = TE(); cairo.cairo_text_extents(cr, ch.encode(), ctypes.byref(te))
        cairo.cairo_destroy(cr); cairo.cairo_surface_destroy(s)
        left, top = math.floor(te.x_bearing) - 1, math.floor(te.y_bearing) - 1
        w = 0 if te.width == 0 else math.ceil(te.x_bearing + te.width) + 1 - left
        h = 0 if te.height == 0 else math.ceil(te.y_bearing + te.height) + 1 - top
        off = len(pool)
        if w and h:
            s, cr = surface(A8, w, h); font_setup(cr, px, weight, family)
            cairo.cairo_set_source_rgba(cr, 1, 1, 1, 1)
            cairo.cairo_move_to(cr, -left, -top); cairo.cairo_show_text(cr, ch.encode())
            pool += pixels(s, w, h, A8)
            cairo.cairo_destroy(cr); cairo.cairo_surface_destroy(s)
        glyphs.append((left, top, w, h, round(te.x_advance * 64), off))
    return round(fe.ascent), round(fe.descent), glyphs

def picture(size, units, draw):
    """size px square, `units` user units across it, centred on 0,0."""
    s, cr = surface(ARGB32, size, size)
    cairo.cairo_translate(cr, size / 2, size / 2); cairo.cairo_scale(cr, size / units, size / units)
    draw(cr)
    px = pixels(s, size, size, ARGB32)
    cairo.cairo_destroy(cr); cairo.cairo_surface_destroy(s)
    return px

def fill_stroke(cr, fill, stroke, width):
    if fill: cairo.cairo_set_source_rgba(cr, *fill); cairo.cairo_fill_preserve(cr)
    cairo.cairo_set_source_rgba(cr, *stroke); cairo.cairo_set_line_width(cr, width); cairo.cairo_stroke(cr)

def cupcake(cr):
    """A cupcake whose cup is a toolbox."""
    cairo.cairo_translate(cr, 0, 1)
    cairo.cairo_set_line_cap(cr, 1); cairo.cairo_set_line_join(cr, 1)
    blue, amber = hexrgb('#a6c8f5'), hexrgb('#f0c98a')
    m, l, c = cairo.cairo_move_to, cairo.cairo_line_to, cairo.cairo_curve_to
    def box(x, y, w, h, r):
        cairo.cairo_new_path(cr)
        for cx, cy, a in ((x + w - r, y + r, -.5), (x + w - r, y + h - r, 0), (x + r, y + h - r, .5), (x + r, y + r, 1)):
            cairo.cairo_arc(cr, cx, cy, r, a * math.pi, (a + .5) * math.pi)
        cairo.cairo_close_path(cr)
    box(-42, 2, 84, 46, 8); fill_stroke(cr, hexrgb('#6e4c17'), amber, 5)
    m(cr, -42, 22); l(cr, 42, 22); fill_stroke(cr, None, amber, 5)
    box(-9, 15, 18, 15, 4); fill_stroke(cr, hexrgb('#f3dda8'), amber, 5)
    m(cr, -42, 4); c(cr, -52, -12, -34, -26, -22, -20); c(cr, -22, -40, 2, -46, 10, -30)
    c(cr, 22, -42, 44, -30, 36, -14); c(cr, 50, -10, 48, 6, 36, 4); cairo.cairo_close_path(cr)
    fill_stroke(cr, hexrgb('#2f5c94'), blue, 5)
    cairo.cairo_new_path(cr)
    cairo.cairo_arc(cr, 6, -44, 9, 0, 2 * math.pi)
    fill_stroke(cr, hexrgb('#e8838a'), hexrgb('#ffc2c4'), 4)

def pattern():
    """The Toolbox's dark pattern, a PNG with a palette: its width, height, palette (0xAARRGGBB) and a byte for each pixel."""
    d = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../updater-app/res/drawable-night-nodpi/dessert_pattern.png'), 'rb').read()
    at, part = 8, {}
    while at < len(d):
        n, kind = struct.unpack('>I4s', d[at:at + 8])
        part[kind] = part.get(kind, b'') + d[at + 8:at + 8 + n]
        at += n + 12
    w, h, depth, colour, _, _, lace = struct.unpack('>IIBBBBB', part[b'IHDR'])
    assert (depth, colour, lace) == (8, 3, 0), 'not a plain 8-bit palette PNG'
    raw, rows, last = zlib.decompress(part[b'IDAT']), bytearray(), bytes(w)
    for y in range(h):
        kind, row = raw[y * (w + 1)], bytearray(raw[y * (w + 1) + 1:(y + 1) * (w + 1)])
        for x in range(w):
            a, b, c = row[x - 1] if x else 0, last[x], last[x - 1] if x else 0
            if kind == 4:
                p = a + b - c
                a = min((abs(p - a), 0, a), (abs(p - b), 1, b), (abs(p - c), 2, c))[2]
            row[x] = row[x] + (0, a, b, (a + b) // 2, a)[kind] & 255
        rows += row
        last = row
    rgb, alpha = part[b'PLTE'], part.get(b'tRNS', b'')
    colours = [(alpha[i] if i < len(alpha) else 255) << 24 | int.from_bytes(rgb[3 * i:3 * i + 3], 'big') for i in range(len(rgb) // 3)]
    return w, h, colours + [0] * (256 - len(colours)), rows

def badge(color, mark):
    def draw(cr):   # 80 units across: a 40-radius circle, its mark in a 34-unit box (Gemini's 24-unit icon at 34 px)
        cairo.cairo_arc(cr, 0, 0, 39.5, 0, 2 * math.pi)
        fill_stroke(cr, hexrgb(color, 0.10), hexrgb(color, 0.35), 1)
        k = 34 / 24
        cairo.cairo_set_line_cap(cr, 1); cairo.cairo_set_line_join(cr, 1)
        for i, (x, y) in enumerate(mark):
            (cairo.cairo_move_to if i == 0 else cairo.cairo_line_to)(cr, x * k - 17, y * k - 17)
        fill_stroke(cr, None, hexrgb('#e6ecf4'), 2 * k)
    return draw

def bang(cr):
    cairo.cairo_arc(cr, 0, 0, 39.5, 0, 2 * math.pi)
    fill_stroke(cr, hexrgb('#e8838a', 0.10), hexrgb('#e8838a', 0.45), 1)
    cairo.cairo_set_line_cap(cr, 1)
    cairo.cairo_move_to(cr, 0, -13); cairo.cairo_line_to(cr, 0, 4)
    fill_stroke(cr, None, hexrgb('#e6ecf4'), 2.8)
    cairo.cairo_arc(cr, 0, 12, 1.9, 0, 2 * math.pi); cairo.cairo_set_source_rgba(cr, *hexrgb('#e6ecf4')); cairo.cairo_fill(cr)

# The installer's screens (panel.c) come in any size, so they get everything once, large, and make it smaller themselves.
ATLASES = ((128, 0, FAMILY), (128, 1, FAMILY), (88, 0, b'DejaVu Sans Mono'))
ART_PX, ICON_PX = 860, 96
# 24 units across, lines 2 wide; each part: points to connect, 'z' at the end closes it
def rbox(x, y, w, h): return [(x, y), (x + w, y), (x + w, y + h), (x, y + h), 'z']
ICONS = {
    'usb': [rbox(7, 9, 10, 12), [(9, 9), (9, 3), (15, 3), (15, 9)]],
    'install': [[(12, 4), (12, 15)], [(7, 11), (12, 16), (17, 11)], [(5, 20), (19, 20)]],
    'play': [[(8, 5), (19, 12), (8, 19), 'z']],
    'split': [rbox(3, 5, 18, 14), [(12, 5), (12, 19)]],
    'disk': [rbox(3, 5, 18, 14), [(7, 15), (7.1, 15)], [(11, 15), (17, 15)]],
    'x': [[(6, 6), (18, 18)], [(18, 6), (6, 18)]],
    'check': [[(4, 12), (9, 17), (20, 6)]],
    'go': [[(4, 12), (20, 12)], [(14, 6), (20, 12), (14, 18)]],
    'up': [[(12, 19), (12, 5)], [(6, 11), (12, 5), (18, 11)]],
    'down': [[(12, 5), (12, 19)], [(6, 13), (12, 19), (18, 13)]],
    'lock': [rbox(5, 11, 14, 9), [(8, 11), (8, 7), (9.5, 4.5), (12, 3.6), (14.5, 4.5), (16, 7), (16, 11)]],
    'update': [[(20, 12), (18.5, 7.2), (14.8, 4.5), (10, 4.3), (6, 7)], [(4, 12), (5.5, 16.8), (9.2, 19.5), (14, 19.7), (18, 17)], [(6, 3), (6, 7), (10, 7)], [(18, 21), (18, 17), (14, 17)]],
    'log': [[(6, 3), (14, 3), (18, 7), (18, 21), (6, 21), 'z'], [(9, 11), (15, 11)], [(9, 15), (15, 15)]],
    'power': [[(12, 3), (12, 12)], [(7.5, 6), (5, 9), (4.4, 13), (6, 17), (9.5, 19.7), (14.5, 19.7), (18, 17), (19.6, 13), (19, 9), (16.5, 6)]],
    'warn': [[(12, 4), (21, 19), (3, 19), 'z'], [(12, 10), (12, 13.5)], [(12, 16.2), (12.1, 16.2)]],
}
def icon(parts):
    s, cr = surface(A8, ICON_PX, ICON_PX)
    cairo.cairo_scale(cr, ICON_PX / 24, ICON_PX / 24)
    cairo.cairo_set_line_cap(cr, 1); cairo.cairo_set_line_join(cr, 1); cairo.cairo_set_line_width(cr, 2)
    cairo.cairo_set_source_rgba(cr, 1, 1, 1, 1)
    for part in parts:
        for i, at in enumerate(part):
            if at == 'z': cairo.cairo_close_path(cr)
            else: (cairo.cairo_line_to if i else cairo.cairo_move_to)(cr, *at)
        cairo.cairo_stroke(cr)
    px = pixels(s, ICON_PX, ICON_PX, A8)
    cairo.cairo_destroy(cr); cairo.cairo_surface_destroy(s)
    return px

def main(out):
    gpool, ipool, scales = bytearray(), [], []
    for sc in SCALES:
        imgs = []
        for size, units, draw in ((round(96 * sc), 120, cupcake), (round(80 * sc), 80, badge('#a6c8f5', [(20, 6), (9, 17), (4, 12)])),
                                  (round(80 * sc), 80, bang), (round(216 * sc), 120, cupcake)):   # (the last: the start screen's)
            imgs.append((size, size, len(ipool))); ipool += picture(size, units, draw)
        fonts = [render_font(px * sc, wt, gpool) for px, wt in FONTS]
        scales.append((sc, imgs, fonts))
    atlases = [(px, *render_font(px, wt, gpool, fam)) for px, wt, fam in ATLASES]
    o = ['/* generated by tools/bootsplash/make_assets.py: do not edit */',
         f'#define NSCALES {len(SCALES)}', f'#define NFONTS {len(FONTS)}', f'#define NGLYPHS {len(CHARS)}',
         'typedef struct { short left, top; unsigned short w, h; int adv64; unsigned off; } glyph_t;',
         'typedef struct { short ascent, descent; glyph_t g[NGLYPHS]; } font_t;',
         'typedef struct { unsigned short w, h; unsigned off; } img_t;',
         'typedef struct { float scale; img_t logo, ok, bad, big; font_t font[NFONTS]; } scale_t;']
    o.append('static const unsigned char glyph_pool[] = {')
    o += [','.join(str(b) for b in gpool[i:i + 40]) + ',' for i in range(0, len(gpool), 40)]
    o.append('0};')
    o.append('static const unsigned img_pool[] = {')
    o += [','.join('0x%08x' % v for v in ipool[i:i + 12]) + ',' for i in range(0, len(ipool), 12)]
    o.append('0};')
    o.append('static const scale_t scales[NSCALES] = {')
    for sc, imgs, fonts in scales:
        o.append('{%.2ff,' % sc + ','.join('{%d,%d,%d}' % i for i in imgs) + ',{')
        for asc, desc, gl in fonts:
            o.append('{%d,%d,{' % (asc, desc) + ','.join('{%d,%d,%d,%d,%d,%d}' % g for g in gl) + '}},')
        o.append('}},')
    o.append('};')
    o.append('typedef struct { float px; short ascent, descent; glyph_t g[NGLYPHS]; } atlas_t;')
    o.append('static const atlas_t atlas[] = {')
    for px, asc, desc, gl in atlases:
        o.append('{%d,%d,%d,{' % (px, asc, desc) + ','.join('{%d,%d,%d,%d,%d,%d}' % g for g in gl) + '}},')
    o.append('};')
    o += [f'#define ART_PX {ART_PX}', f'#define ICON_PX {ICON_PX}', f'#define NICONS {len(ICONS)}',
          'static const char *const icon_name[NICONS] = {' + ','.join(f'"{n}"' for n in ICONS) + '};']
    for kind, name, data, fmt, step in (('unsigned char', 'icon_pool', b''.join(icon(i) for i in ICONS.values()), '%d', 60),
                                        ('unsigned', 'art_pool', picture(ART_PX, 112, cupcake), '0x%08x', 12)):
        o.append(f'static const {kind} {name}[] = {{')
        o += [','.join(fmt % v for v in data[i:i + step]) + ',' for i in range(0, len(data), step)]
        o.append('0};')
    w, h, colours, rows = pattern()
    o += [f'#define TILE_W {w}', f'#define TILE_H {h}', '#define TILE_SCALE 1.5f   /* its pixels to one of 1080p */',
          'static const unsigned tile_colour[256] = {' + ','.join('0x%08x' % c for c in colours) + '};', 'static const unsigned char tile[] = {']
    o += [','.join(map(str, rows[i:i + 60])) + ',' for i in range(0, len(rows), 60)]
    o.append('0};')
    open(out, 'w').write('\n'.join(o) + '\n')

main(sys.argv[1])
