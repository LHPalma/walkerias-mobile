"""
Gera app/src/main/assets/rail/sao-paulo.json (linhas e estações sobre trilhos) a partir da
resposta do Overpass para tools/rail/rail.overpassql.

uso: python3 -I build.py <overpass.json> <saida.json>

- Uma linha por route_master com número (Metrô, CPTM, ViaQuatro, ViaMobilidade, TIC); serviços
  "Expresso" ficam de fora. A ordem das estações vem do sentido com mais paradas.
- Estação = a railway=station mais perto (até 400 m) de cada parada da linha. Estações com o
  mesmo nome (sem acento, sem pontuação) a até 800 m viram uma só: é a baldeação.
- Trecho (hop) = o pedaço do trilho entre duas estações seguidas, simplificado a 5 m.
"""
import json, math, re, sys, unicodedata

src, out = sys.argv[1], sys.argv[2]
raw = open(src, encoding='utf-8').read()
if 'Ã' in raw:  # resposta gravada como Latin-1 pelo PowerShell
    raw = raw.encode('latin-1').decode('utf-8')
d = json.loads(raw)
els = d['elements']
nodes = {e['id']: e for e in els if e['type'] == 'node'}
stations = [e for e in els if e.get('tags', {}).get('railway') == 'station' and e['tags'].get('name')]

def ll(e):
    if 'lat' in e: return (e['lat'], e['lon'])
    c = e.get('center'); return (c['lat'], c['lon'])

def dist(a, b):
    dy = (a[0] - b[0]) * 110574; dx = (a[1] - b[1]) * 111320 * math.cos(math.radians(a[0])); return math.hypot(dx, dy)

def norm(name):
    s = unicodedata.normalize('NFKD', name).encode('ascii', 'ignore').decode().lower()
    s = re.sub(r'^esta[cç][aã]o\s+', '', s)
    return re.sub(r'[^a-z0-9]', '', s)

def clean(name):
    return re.sub(r'^Estação\s+', '', name).strip()

OPS = {
    'Companhia do Metropolitano de São Paulo': 'METRÔ', 'ViaQuatro': 'VIAQUATRO',
    'ViaMobilidade Linhas 5 e 17': 'VIAMOBILIDADE', 'ViaMobilidade Linhas 8 e 9': 'VIAMOBILIDADE',
    'Companhia Paulista de Trens Metropolitanos': 'CPTM', 'TIC Trens': 'TIC TRENS',
}

routes = [e for e in els if e['type'] == 'relation' and e['tags'].get('type') == 'route']
masters = [e for e in els if e['type'] == 'relation' and e['tags'].get('type') == 'route_master']

# complexos de estação
complexes = []  # {id, name, key, pos}
def complex_for(stop):
    p = ll(stop)
    best = None
    for s in stations:
        dd = dist(p, ll(s))
        if dd <= 400 and (best is None or dd < best[0]): best = (dd, s)
    name = clean(best[1]['tags']['name']) if best else clean(stop.get('tags', {}).get('name', '?'))
    pos = ll(best[1]) if best else p
    key = norm(name)
    for c in complexes:
        if c['key'] == key and dist(c['pos'], pos) <= 800: return c
    c = {'id': 's%d' % (best[1]['id'] if best else stop['id']), 'name': name, 'key': key, 'pos': pos}
    complexes.append(c)
    return c

def chain(ways):
    """Junta os trechos em ordem numa linha só, virando os que vierem ao contrário."""
    line = []
    for w in ways:
        g = [(p['lat'], p['lon']) for p in w['geometry']]
        if not line: line = g; continue
        end = line[-1]
        if dist(end, g[0]) <= dist(end, g[-1]):
            line += g[1:] if g[0] == end else g
        else:
            g = g[::-1]; line += g[1:] if g[0] == end else g
    # primeiro trecho pode ter vindo invertido
    return line

def simplify(pts, tol):
    if len(pts) < 3: return pts
    def perp(p, a, b):
        ax, ay = a[1] * 101900, a[0] * 110574; bx, by = b[1] * 101900, b[0] * 110574; px, py = p[1] * 101900, p[0] * 110574
        dx, dy = bx - ax, by - ay; L = dx * dx + dy * dy
        if L == 0: return math.hypot(px - ax, py - ay)
        t = max(0, min(1, ((px - ax) * dx + (py - ay) * dy) / L)); return math.hypot(px - ax - t * dx, py - ay - t * dy)
    keep = [False] * len(pts); keep[0] = keep[-1] = True; stack = [(0, len(pts) - 1)]
    while stack:
        i, j = stack.pop(); m, k = 0, -1
        for x in range(i + 1, j):
            dd = perp(pts[x], pts[i], pts[j])
            if dd > m: m, k = dd, x
        if m > tol: keep[k] = True; stack += [(i, k), (k, j)]
    return [p for p, kk in zip(pts, keep) if kk]

lines = []
for m in masters:
    ref = m['tags'].get('ref')
    if not ref: continue
    rs = [r for r in routes if r['tags'].get('ref') == ref and not r['tags'].get('name', '').startswith('Expresso')]
    if not rs: continue
    r = max(rs, key=lambda r: sum(1 for x in r['members'] if x['role'].startswith('stop')))
    stops = [nodes[x['ref']] for x in r['members'] if x['type'] == 'node' and x['role'].startswith('stop') and x['ref'] in nodes]
    cs = []
    for s in stops:
        c = complex_for(s)
        if not cs or cs[-1] is not c: cs.append(c)
    ways = [x for x in r['members'] if x['type'] == 'way' and 'geometry' in x and x['role'] in ('', 'route', 'forward', 'backward')]
    poly = chain(ways)
    if dist(poly[0], cs[0]['pos']) > dist(poly[-1], cs[0]['pos']): poly = poly[::-1]
    # projeta cada estação no trilho, sempre para frente
    idx = []; start = 0
    for c in cs:
        best = min(range(start, len(poly)), key=lambda i: dist(poly[i], c['pos']))
        idx.append(best); start = best
    hops = []
    for a, b in zip(idx, idx[1:]):
        seg = poly[a:b + 1] if b > a else [poly[a], poly[b]]
        seg = simplify(seg, 5)
        hops.append([v for p in seg for v in (round(p[0] * 1e5), round(p[1] * 1e5))])
    t = m['tags']; name = t.get('name', 'Linha ' + ref)
    lines.append({
        'id': ref, 'ref': ref, 'n': name, 'short': name.split(' - ', 1)[-1].upper() if ' - ' in name else name.upper(),
        'c': (t.get('colour') or r['tags'].get('colour') or '#888888').upper(), 'k': r['tags'].get('route'),
        'op': OPS.get(t.get('operator') or r['tags'].get('operator', ''), (t.get('operator') or '').upper()),
        'st': [c['id'] for c in cs], 'hops': hops,
    })
lines.sort(key=lambda l: int(l['ref']))
used = {s for l in lines for s in l['st']}
st = [{'id': c['id'], 'n': c['name'], 'l': [round(c['pos'][0], 6), round(c['pos'][1], 6)]} for c in complexes if c['id'] in used]
json.dump({'v': 1, 'city': 'São Paulo', 'source': '© OpenStreetMap contributors (ODbL)', 'stations': st, 'lines': lines},
          open(out, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
for l in lines:
    km = 0
    for h in l['hops']:
        pts = [(h[i] / 1e5, h[i + 1] / 1e5) for i in range(0, len(h), 2)]
        km += sum(dist(a, b) for a, b in zip(pts, pts[1:]))
    print(l['ref'], l['short'], l['op'], len(l['st']), 'estações', round(km / 1000, 1), 'km')
inter = [s for s in st if sum(s['id'] in l['st'] for l in lines) > 1]
print(len(st), 'estações,', len(inter), 'de baldeação:', ', '.join(s['n'] for s in inter))
