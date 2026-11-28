"""
Gera os glifos SDF (formato PBF do MapLibre) de uma fonte TTF/WOFF, em faixas de 256
caracteres, com as mesmas convenções do node-fontnik: 24 px, borda de 3 px, raio 8, corte 0,25.

uso: python3 -I gen.py [--serif-i] <saida> <nome-da-fonte> <arquivo.ttf> [<outro.ttf> ...]
Cada caractere vem do primeiro arquivo que o tiver (latin, depois latin-ext...).

--serif-i: para fontes pixeladas em que o I é um traço de 1 pixel (Silkscreen), desenha
serifas em cima e embaixo (I com 3 pixels de largura), inclusive nas versões acentuadas.
"""
import os, sys
import numpy as np
import freetype
from scipy.ndimage import distance_transform_edt
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pbf

SIZE, BUFFER, RADIUS, CUTOFF, SCALE = 24, 3, 8, 0.25, 8


def faces(paths):
    out = []
    for p in paths:
        f = freetype.Face(p)
        f.set_pixel_sizes(0, SIZE * SCALE)
        out.append(f)
    return out


SERIF_I = set('IÌÍÎÏĨĪĬĮİ')


def add_serifs(bits, left, top, unit):
    """
    Serifas no I de uma fonte pixelada. [bits] é o bitmap em escala alta com a linha de base
    na última linha; [unit] é o tamanho de um pixel do desenho. Barras de 3 pixels no topo e
    na base da haste, e o glifo anda 1 pixel para a direita para não encostar no vizinho.
    """
    rows, cols = bits.shape
    cap = bits[rows - 5 * unit:, :]
    sc = int(np.where(cap.any(axis=0))[0].min())
    x0 = min(0, sc - unit)
    x1 = max(cols, sc + 2 * unit)
    out = np.zeros((rows, x1 - x0), dtype=bool)
    out[:, -x0:-x0 + cols] = bits
    st = sc - x0
    out[rows - 5 * unit:rows - 4 * unit, st - unit:st + 2 * unit] = True
    out[rows - unit:, st - unit:st + 2 * unit] = True
    return out, left + x0 + unit, top


def glyph(face, low, cp, ascender, serif_unit=None):
    if serif_unit and chr(cp) in SERIF_I:
        return serif_glyph(face, low, cp, ascender, serif_unit)
    # Caixa e avanço medidos a 24 px sem hinting, como o fontnik.
    low.load_char(chr(cp), freetype.FT_LOAD_NO_HINTING)
    lg = low.glyph
    adv = int(lg.metrics.horiAdvance / 64)
    cb = lg.outline.get_cbox()
    if cb.xMax <= cb.xMin or cb.yMax <= cb.yMin:
        return {'id': cp, 'width': 0, 'height': 0, 'left': 0, 'top': -ascender, 'advance': adv}
    left = int(round(cb.xMin / 64)); right = int(round(cb.xMax / 64))
    top = int(round(cb.yMax / 64)); bottom = int(round(cb.yMin / 64))
    w, h = right - left, top - bottom
    # Contorno em escala alta para a distância sair precisa.
    face.load_char(chr(cp), freetype.FT_LOAD_RENDER | freetype.FT_LOAD_NO_HINTING | freetype.FT_LOAD_TARGET_NORMAL)
    g = face.glyph
    bm = g.bitmap
    W, H = (w + 2 * BUFFER) * SCALE, (h + 2 * BUFFER) * SCALE
    canvas = np.zeros((H, W), dtype=bool)
    if bm.width and bm.rows:
        hi = np.array(bm.buffer, dtype=np.uint8).reshape(bm.rows, bm.pitch)[:, :bm.width] >= 128
        ox = g.bitmap_left - (left - BUFFER) * SCALE
        oy = (top + BUFFER) * SCALE - g.bitmap_top
        x0, y0 = max(ox, 0), max(oy, 0)
        x1, y1 = min(ox + bm.width, W), min(oy + bm.rows, H)
        canvas[y0:y1, x0:x1] = hi[y0 - oy:y1 - oy, x0 - ox:x1 - ox]
    return {'id': cp, 'bitmap': sdf(canvas, w, h), 'width': w, 'height': h, 'left': left, 'top': top - ascender, 'advance': adv}


def serif_glyph(face, low, cp, ascender, unit):
    low.load_char(chr(cp), freetype.FT_LOAD_NO_HINTING)
    adv = int(low.glyph.metrics.horiAdvance / 64) + 2 * unit // SCALE
    face.load_char(chr(cp), freetype.FT_LOAD_RENDER | freetype.FT_LOAD_NO_HINTING | freetype.FT_LOAD_TARGET_NORMAL)
    g = face.glyph
    bm = g.bitmap
    bits = np.array(bm.buffer, dtype=np.uint8).reshape(bm.rows, bm.pitch)[:, :bm.width] >= 128
    bits, lh, th = add_serifs(bits, g.bitmap_left, g.bitmap_top, unit)
    left, top = lh // SCALE, th // SCALE
    h, w = bits.shape[0] // SCALE, bits.shape[1] // SCALE
    W, H = (w + 2 * BUFFER) * SCALE, (h + 2 * BUFFER) * SCALE
    canvas = np.zeros((H, W), dtype=bool)
    canvas[BUFFER * SCALE:BUFFER * SCALE + bits.shape[0], BUFFER * SCALE:BUFFER * SCALE + bits.shape[1]] = bits
    return {'id': cp, 'bitmap': sdf(canvas, w, h), 'width': w, 'height': h, 'left': left, 'top': top - ascender, 'advance': adv}


def sdf(canvas, w, h):
    outside = distance_transform_edt(~canvas)
    inside = distance_transform_edt(canvas)
    signed = (outside - inside) / SCALE
    c = SCALE // 2
    sampled = signed[c::SCALE, c::SCALE][:h + 2 * BUFFER, :w + 2 * BUFFER]
    return np.clip(255 - 255 * (sampled / RADIUS + CUTOFF), 0, 255).round().astype(np.uint8).tobytes()


def main(out, name, *paths):
    serif = False
    if out == '--serif-i':
        serif = True
        out, name, *paths = name, *paths
    fs = faces(paths)
    lows = []
    for p in paths:
        f = freetype.Face(p)
        f.set_pixel_sizes(0, SIZE)
        lows.append(f)
    ascender = int(round(lows[0].size.ascender / 64))
    # Pixel do desenho em escala alta = largura do traço do I.
    unit = None
    if serif:
        fs[0].load_char('I', freetype.FT_LOAD_RENDER | freetype.FT_LOAD_NO_HINTING)
        unit = fs[0].glyph.bitmap.width
    os.makedirs(out, exist_ok=True)
    total = 0
    for start in range(0, 65536, 256):
        rng = f'{start}-{start + 255}'
        glyphs = []
        for cp in range(start, start + 256):
            k = next((i for i, f in enumerate(fs) if f.get_char_index(cp)), None)
            if k is None or cp < 32:
                continue
            glyphs.append(glyph(fs[k], lows[k], cp, ascender, unit))
        with open(os.path.join(out, f'{rng}.pbf'), 'wb') as fh:
            fh.write(pbf.encode(name, rng, glyphs))
        total += len(glyphs)
    print(name, 'ascender', ascender, 'glifos', total)


if __name__ == '__main__':
    main(*sys.argv[1:])
