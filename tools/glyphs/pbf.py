"""Leitura e escrita mínimas do formato de glifos do MapLibre (glyphs.proto)."""

def _varint(b, i):
    r = s = 0
    while True:
        x = b[i]; i += 1
        r |= (x & 0x7F) << s; s += 7
        if x < 0x80: return r, i

def _fields(b):
    i = 0
    while i < len(b):
        key, i = _varint(b, i)
        f, t = key >> 3, key & 7
        if t == 0:
            v, i = _varint(b, i)
        elif t == 2:
            n, i = _varint(b, i); v = b[i:i + n]; i += n
        else:
            raise ValueError(t)
        yield f, t, v

def unzig(n): return (n >> 1) ^ -(n & 1)

def decode(b):
    stacks = []
    for f, t, v in _fields(b):
        if f != 1: continue
        st = {'glyphs': []}
        for f2, t2, v2 in _fields(v):
            if f2 == 1: st['name'] = v2.decode()
            elif f2 == 2: st['range'] = v2.decode()
            elif f2 == 3:
                g = {}
                for f3, t3, v3 in _fields(v2):
                    k = {1: 'id', 2: 'bitmap', 3: 'width', 4: 'height', 5: 'left', 6: 'top', 7: 'advance'}[f3]
                    g[k] = unzig(v3) if f3 in (5, 6) else v3
                st['glyphs'].append(g)
        stacks.append(st)
    return stacks

def _enc_varint(n):
    out = bytearray()
    while True:
        x = n & 0x7F; n >>= 7
        if n: out.append(x | 0x80)
        else: out.append(x); return bytes(out)

def _key(f, t): return _enc_varint((f << 3) | t)
def _zig(n): return (n << 1) ^ (n >> 31)
def _len(f, data): return _key(f, 2) + _enc_varint(len(data)) + data

def encode(name, rng, glyphs):
    body = _len(1, name.encode()) + _len(2, rng.encode())
    for g in glyphs:
        gb = _key(1, 0) + _enc_varint(g['id'])
        if g.get('bitmap'): gb += _len(2, bytes(g['bitmap']))
        gb += _key(3, 0) + _enc_varint(g['width']) + _key(4, 0) + _enc_varint(g['height'])
        gb += _key(5, 0) + _enc_varint(_zig(g['left']) & 0xFFFFFFFF) + _key(6, 0) + _enc_varint(_zig(g['top']) & 0xFFFFFFFF)
        gb += _key(7, 0) + _enc_varint(g['advance'])
        body += _len(3, gb)
    return _len(1, body)
