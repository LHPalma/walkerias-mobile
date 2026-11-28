"""
Desenha um texto a partir dos glifos .pbf gerados, como o MapLibre faz (amplia o SDF e
corta na borda), para conferir a fonte sem abrir o app.

uso: python3 -I preview.py <pasta-dos-pbf> <saida.png> "AVENIDA PAULISTA" ["OUTRO TEXTO" ...]
"""
import os
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pbf  # noqa: E402

BUFFER = 3
EDGE = 191  # 255 * (1 - corte de 0,25): o valor do SDF na borda da letra
BG = np.array([0x0B, 0x0C, 0x0D])
FG = np.array([0xA0, 0xA6, 0xAB])


def load(folder, text):
    glyphs = {}
    for start in sorted({ord(c) // 256 * 256 for c in text}):
        path = os.path.join(folder, f'{start}-{start + 255}.pbf')
        for g in pbf.decode(open(path, 'rb').read())[0]['glyphs']:
            glyphs[g['id']] = g
    return glyphs


def render(glyphs, text, scale=0.5, spacing=1):
    gs = [glyphs[ord(c)] for c in text if ord(c) in glyphs]
    width = int(sum(g['advance'] + spacing for g in gs) * scale) + 40
    height = int(40 * scale)
    canvas = np.zeros((height, width))
    x = 10.0
    for g in gs:
        if g.get('bitmap'):
            w, h = g['width'] + 2 * BUFFER, g['height'] + 2 * BUFFER
            a = np.frombuffer(g['bitmap'], np.uint8).reshape(h, w)
            a = np.asarray(Image.fromarray(a).resize((max(1, round(w * scale)), max(1, round(h * scale))), Image.BILINEAR)).astype(float)
            alpha = np.clip((a - EDGE) / 12 + 0.5, 0, 1)
            # top é negativo para cima: a borda de cima do glifo fica em y = -top.
            px = int(round(x + (g['left'] - BUFFER) * scale))
            py = int(round((-g['top'] - BUFFER + 6) * scale))
            hh, ww = min(alpha.shape[0], height - py), min(alpha.shape[1], width - px)
            canvas[py:py + hh, px:px + ww] = np.maximum(canvas[py:py + hh, px:px + ww], alpha[:hh, :ww])
        x += (g['advance'] + spacing) * scale
    return canvas


def main(folder, out, *texts):
    glyphs = load(folder, ''.join(texts))
    rows = [render(glyphs, t) for t in texts]
    width = max(r.shape[1] for r in rows)
    img = np.zeros((sum(r.shape[0] for r in rows), width, 3))
    y = 0
    for r in rows:
        h, w = r.shape
        img[y:y + h, :w] = BG + (FG - BG) * r[..., None]
        img[y:y + h, w:] = BG
        y += h
    Image.fromarray(img.astype(np.uint8)).resize((width * 3, img.shape[0] * 3), Image.NEAREST).save(out)


if __name__ == '__main__':
    main(*sys.argv[1:])
