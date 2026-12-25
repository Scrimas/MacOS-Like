# SPDX-License-Identifier: GPL-3.0-or-later
# The pack's icons. build.sh runs this in place of the main part of setup.sh's
# step_5, after its constants and functions (C, MASK, BASE, brand_palette(),
# prepare(), ...), so the tiles are the desktop theme's. Each worklist line is
# "drawable<TAB>source[<TAB>holes|page]", the source a theme SVG or originals/PACKAGE.
import numpy as np

PX = 384
OUT = 'build/res/drawable-nodpi'
BOX = (MARGIN, MARGIN, MARGIN + TILE, MARGIN + TILE)
IN_MASK = np.asarray(MASK) == 255
BG_TOL = 24           # levels a foreground pixel may differ from the background
MIN_CONTRAST = 2.3    # of the art's outline on the graphite tile (WCAG ratio)
FLOOR, KNEE = .14, .22  # raised() moves luminances 0..KNEE to FLOOR..KNEE

def on_canvas(im):
    out = Image.new('RGBA', (C, C), (0, 0, 0, 0))
    out.paste(im.convert('RGBA').resize((TILE, TILE), Image.LANCZOS), BOX[:2])
    return out

def shifted(a, dx, dy):
    """a moved by (dx, dy), edges repeated."""
    ys = np.clip(np.arange(C) - dy, 0, C - 1)
    xs = np.clip(np.arange(C) - dx, 0, C - 1)
    return a[ys][:, xs]

def grow(m, r):
    for _ in range(r):
        w = m.copy()
        w[1:] |= m[:-1]
        w[:-1] |= m[1:]
        w[:, 1:] |= m[:, :-1]
        w[:, :-1] |= m[:, 1:]
        m = w
    return m

def flood(m, within):
    """m spread through the pixels of within it touches."""
    while True:
        wider = m | (grow(m, 1) & within)
        if (wider == m).all():
            return m
        m = wider

def ink(fg):
    """black and dark grey pixels"""
    return (fg[..., 3] >= 200) & (np.ptp(fg[..., :3], axis=-1) <= 16) & (fg[..., :3].max(-1) < 90)

def cut_out(fg, bg, inside=False, reach=3, tol=BG_TOL):
    """fg without what could not be seen on bg: areas of bg's colour that reach
    the outside (the white square around Google Maps' pin). Their anti-aliased
    border is unmixed from bg, or it stays behind as a halo. Enclosed areas may
    be art (YouTube's white triangle): only those touching inside go too.
    reach is how wide a soft border gets, a multiple of 3."""
    f, b = fg[..., :3], bg[..., :3]
    off = np.abs(f - b).max(-1)
    clear = fg[..., 3] < 30
    same = clear | (off <= tol)
    out = flood(clear | (same & (grow(~IN_CANVAS, 1) | inside)), same)
    # specks of image compression inside such an area
    near = np.asarray(Image.fromarray((out * 255).astype('uint8')).filter(
        ImageFilter.BoxBlur(4)))
    out |= (near > 160) & (off < 90)
    cut = out & ~clear
    if not cut.any():
        return fg
    # the border: c = al * art + (1 - al) * bg, art the farthest colour nearby
    art, far = f.copy(), np.where(out, -1, off)
    for dx in range(-reach, reach + 1, reach // 3):
        for dy in range(-reach, reach + 1, reach // 3):
            o = shifted(np.where(out, -1, off), dx, dy)
            better = o > far
            far = np.where(better, o, far)
            art[better] = shifted(f, dx, dy)[better]
    # a border without strong art is no border: the cut ran into art of bg's colour,
    # or, on white, into a soft shadow, which goes too
    border = grow(cut, 1) & ~out & IN_MASK
    if border.any() and (far[border] < tol + 30).mean() > 0.3:
        on_white = tol == BG_TOL and np.median(b[IN_MASK]) > 230
        return cut_out(fg, bg, inside, reach, 2 * tol) if on_white else fg
    d = art - b
    al = np.clip(((f - b) * d).sum(-1) / np.maximum((d * d).sum(-1), 1), 0.02, 1)
    edge = grow(cut, reach) & ~out
    res = fg.copy()
    res[edge, :3] = np.clip(b + (f - b) / al[..., None], 0, 255)[edge]
    res[edge, 3] = (fg[..., 3] * al)[edge]
    res[out, 3] = 0
    return res

def outline(fg):
    a = fg[..., 3]
    beside = np.minimum.reduce([shifted(a, 4, 0), shifted(a, -4, 0),
                                shifted(a, 0, 4), shifted(a, 0, -4)])
    return (a >= 200) & (beside <= 50) & IN_MASK

def linear(rgb):
    v = rgb / 255
    return np.where(v <= .04045, v / 12.92, ((v + .055) / 1.055) ** 2.4)

def luminance(rgb):
    return linear(rgb) @ np.array([.2126, .7152, .0722])

def lit(fg):
    """black and dark grey ink turned white and light grey, colours kept."""
    rgb = fg[..., :3]
    grey = np.clip((40 - np.ptp(rgb, axis=-1)) / 24, 0, 1)
    l = rgb @ np.array([.299, .587, .114])
    up = np.where(l < 128, 255 - 2 * l, 0) * grey
    res = fg.copy()
    res[..., :3] = np.clip(rgb + up[..., None], 0, 255)
    return res

def raised(fg):
    """dark colours made light enough for graphite, in their own hue."""
    y = np.maximum(luminance(fg[..., :3]), 1e-4)
    up = np.where(y < KNEE, FLOOR + y * (1 - FLOOR / KNEE), y)
    v = linear(fg[..., :3]) * (up / y)[..., None]
    # what a channel can't hold any more goes to white
    over = np.maximum(v.max(-1), 1)
    v /= over[..., None]
    v += (1 - v) * ((up - up / over) / np.maximum(1 - up / over, 1e-4))[..., None]
    res = fg.copy()
    res[..., :3] = 255 * np.where(v <= .0031308, v * 12.92, 1.055 * v ** (1 / 2.4) - .055)
    return res

def night(im):
    """white paper turned graphite and its black ink white, colours kept."""
    rgb, tile = im[..., :3], np.array(TILE_ROW['dark'], float)[:, None]
    grey = np.clip((40 - np.ptp(rgb, axis=-1)) / 24, 0, 1)[..., None]
    paper = np.clip((rgb @ np.array([.299, .587, .114]) - 40) / 195, 0, 1)[..., None]
    white = rgb.min(-1, keepdims=True) / 255      # the paper in a colour's soft edge
    # an evenly pale colour has no paper in it (the wood of Sudoku's pencil)
    pale = white[..., 0] > .4
    even = np.abs(rgb - shifted(rgb, 2, 2)).max(-1) + np.abs(rgb - shifted(rgb, -2, 2)).max(-1) < 12
    white[pale & grow(pale & even & (grey[..., 0] == 0), 4)] = 0
    res = im.copy()
    res[..., :3] = grey * (tile * paper + 255 * (1 - paper)) \
        + (1 - grey) * np.clip(raised(im)[..., :3] - 255 * white + tile * white, 0, 255)
    return res

IN_CANVAS = np.zeros((C, C), bool)
IN_CANVAS[BOX[1]:BOX[3], BOX[0]:BOX[2]] = True
FRAME = IN_CANVAS & grow(~IN_CANVAS, 6)
GRAPHITE = luminance(np.array(TILE_ROW['dark'], float))[:, None]

def is_page(im):
    """mostly white, with art up to the edge (a calendar, a speedometer)"""
    white = (np.ptp(im[..., :3], axis=-1) <= 24) & (im[..., :3].min(-1) > 215)
    return white[IN_MASK].mean() > .5 and .5 < white[FRAME].mean() < .9

def readable(art):
    """art with the parts made light that are too dark for graphite and touch
    nothing lighter (a compass' letters, not the outline of its rose)"""
    solid = art[..., 3] > 60
    light = solid & ((luminance(art[..., :3]) + .05) / (GRAPHITE.mean() + .05) >= MIN_CONTRAST)
    lone = solid & ~flood(light, solid)
    if not lone.any():
        return art
    seen = lit(art) if ink(art)[lone].mean() > 0.5 else raised(art)
    return np.where(grow(lone, 2)[..., None], seen, art)

def layered(bg, fg, mode):
    """(tile without its edge, foreground, edge)"""
    holes = mode == 'holes'
    b, f = (np.asarray(on_canvas(im)).astype(float) for im in (bg, fg))
    seen = np.asarray(Image.alpha_composite(on_canvas(bg), on_canvas(fg))).astype(float)
    frame = seen[FRAME][:, :3]
    paper = np.median(frame, axis=0)
    plain = (np.abs(frame - paper).max(-1) <= BG_TOL).mean() > 0.98
    covered = f[IN_MASK][:, 3].min() > 200  # what is behind it says nothing
    if plain and (covered or np.ptp(paper) <= 16 and np.abs(b[IN_MASK][:, :3] - paper).max() > 64):
        # plain white or black that is not a layer of its own (Affluences has
        # its art on the background, Proton Authenticator white behind the art)
        f, b[IN_CANVAS, :3] = seen, paper
    elif is_page(seen):
        b, f = night(seen), np.zeros_like(f)
    elif covered:
        b, f = seen, np.zeros_like(f)      # a picture
    whole = f
    f = cut_out(whole, b, holes)
    seen = b[IN_MASK][:, :3]
    lo, hi = np.percentile(seen, 1, axis=0), np.percentile(seen, 99, axis=0)
    mid = tuple(int(v) for v in np.median(seen, axis=0))
    rows, rim = None, RIM_BRAND            # a gradient or a picture: kept
    pale = luma(mid) > 0.85 and 16 < np.ptp(mid) <= 52 and (hi - lo).max() <= 10    # cream
    if pale or np.percentile(np.ptp(seen, axis=-1), 99) <= 16 and (hi - lo).max() <= 64:
        light = False
        if luma(mid) > 0.5:
            edge, art = outline(f), f
            if ink(f)[edge].mean() > 0.1:
                # holes in black ink would vanish once the ink is white
                near_ink = grow(ink(whole), 4)
                art = cut_out(whole, b, holes | near_ink)
                if (hi - lo).max() > 10:       # they are white, not of the backdrop's shade
                    art = cut_out(art, np.full_like(b, 255), near_ink)
                art = lit(art)
            ratio = (luminance(art[..., :3]) + .05) / (GRAPHITE + .05)
            if pale:
                f = readable(f)
            elif (ratio[edge] < MIN_CONTRAST).mean() <= 0.3:
                f = art
            elif (hi - lo).max() <= 10:
                f = raised(art)
            else:                          # a shaded backdrop (Expert RAW): kept
                light = True
        rim = BORDER_DARKLINE if light else RIM_GLOW
        if not light:
            rows = TILE_ROW['dark']
    elif (hi - lo).max() <= 10 and colorsys.rgb_to_hls(*(v / 255 for v in mid))[1] >= 0.2:
        rows, rim = tile_rows(*brand_palette(mid)[:2], BRAND_HL['dark'], DARK_HL_SPAN), RIM_BRAND
    if rows is not None:
        b[..., :3] = np.array(rows, float)[:, None]
    else:
        t = np.clip((np.arange(C) - MARGIN) / TILE, 0, 1)
        sheen = BRAND_HL['dark'] * np.maximum(0, 1 - t / DARK_HL_SPAN)
        b[..., :3] += (255 - b[..., :3]) * sheen[:, None, None]
    b[..., 3] = 255
    return [Image.fromarray(a.round().astype('uint8'), 'RGBA') for a in (b, f)] + [rim]

def icon(name, src, mode):
    if src.endswith('.svg'):
        im = load_512(src)
        # the theme's shadow would show in the corners
        im.putalpha(im.getchannel('A').point(
            lambda a: max(0, round((a - SHADOW_A) * 255 / (255 - SHADOW_A)))))
        return im
    if os.path.exists(src + '.bg.png'):
        tile, art, rim = layered(Image.open(src + '.bg.png'), Image.open(src + '.fg.png'), mode)
        im = Image.alpha_composite(Image.alpha_composite(tile, art), rim)
    else:
        whole = Image.open(src + '.png').convert('RGBA')
        corner = whole.getpixel((8, 8))
        if mode == 'page':
            # a page with round corners, a frame and a shadow (Sudoku): past those
            page = whole.crop(whole.getchannel('A').point(lambda a: 255 * (a > 200)).getbbox())
            page = overscan(page, 1.04)
            whole = Image.new('RGBA', page.size, (255, 255, 255, 255))
            whole.alpha_composite(page)
            corner = whole.getpixel((8, 8))
        if mode == 'page' or corner[3] == 255 and max(corner[:3]) - min(corner[:3]) > 16:
            flat = Image.new('RGBA', whole.size, corner)
            tile, art, rim = layered(flat, whole, mode)
            im = Image.alpha_composite(Image.alpha_composite(tile, art), rim)
        else:
            if shape_stats(whole.crop(whole.getbbox()))[0] < 0.82:
                FORCE_GLYPH.add(name)      # a disc stays a disc
            if mode == 'holes':
                art = np.asarray(on_canvas(whole)).astype(float)
                art = cut_out(art, np.full_like(art, 255), True, 9)
                whole = Image.fromarray(art.round().astype('uint8'), 'RGBA')
            light, dark, art = prepare(whole, name)
            if art:
                art = Image.fromarray(readable(np.asarray(art).astype(float)).round().astype('uint8'), 'RGBA')
            im = compose((light, dark, art), 'dark')
    im.putalpha(ImageChops.multiply(im.getchannel('A'), MASK))
    return im

def make(line):
    name, src, mode = (line.split('\t') + [''])[:3]
    im = icon(name, src, mode)
    im.crop(BOX).resize((PX, PX), Image.LANCZOS).save(f'{OUT}/{name}.png')

with ThreadPoolExecutor(os.cpu_count() or 4) as pool:
    done = list(pool.map(make, filter(None, open(worklist).read().splitlines())))
print(f'{len(done)} icons')
