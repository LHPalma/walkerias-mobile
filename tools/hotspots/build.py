"""
Gera app/src/main/assets/hotspots/<cidade>.json a partir da resposta do Overpass.

uso: python3 -I build.py <overpass.json> <saida.json>

Consulta usada para São Paulo (área 3600298285):

[out:json][timeout:170];area(3600298285)->.sp;(
 nwr(area.sp)["tourism"~"^(attraction|museum|viewpoint|artwork|gallery)$"]["name"];
 nwr(area.sp)["historic"~"^(monument|memorial|building|church|ruins|castle|city_gate|archaeological_site|monastery|fort|manor|tomb|heritage|yes)$"]["name"];
 nwr(area.sp)["amenity"~"^(theatre|arts_centre|place_of_worship|library|planetarium)$"]["name"]["wikidata"];
 nwr(area.sp)["leisure"~"^(park|stadium|garden)$"]["name"]["wikidata"];
 nwr(area.sp)["building"~"^(cathedral|church)$"]["name"]["wikidata"];
);out tags bb center;

Regras: com Wikidata entra (é o filtro de "lugar que importa"); sem Wikidata só museu, galeria,
mirante, arte, monumento, memorial, histórico e atração. Mesmo nome a menos de 200 m vira um.
"""
import json, math, sys, collections
src, out = sys.argv[1], sys.argv[2]
d = json.load(open(src))
KIND = [
    ('tourism', 'museum', 'MUSEU'), ('tourism', 'gallery', 'GALERIA'), ('tourism', 'viewpoint', 'MIRANTE'),
    ('tourism', 'artwork', 'ARTE'), ('historic', 'monument', 'MONUMENTO'), ('historic', 'memorial', 'MEMORIAL'),
    ('amenity', 'theatre', 'TEATRO'), ('amenity', 'arts_centre', 'CULTURA'), ('amenity', 'library', 'BIBLIOTECA'),
    ('amenity', 'planetarium', 'PLANETARIO'), ('amenity', 'place_of_worship', 'TEMPLO'), ('building', 'cathedral', 'TEMPLO'),
    ('building', 'church', 'TEMPLO'), ('historic', 'church', 'TEMPLO'), ('leisure', 'stadium', 'ESTADIO'),
    ('leisure', 'park', 'PARQUE'), ('leisure', 'garden', 'JARDIM'), ('historic', '*', 'HISTORICO'), ('tourism', 'attraction', 'ATRACAO'),
]
def kind(t):
    for k, v, name in KIND:
        if k in t and (v == '*' or t[k] == v): return name
    return 'ATRACAO'
def dist(a, b):
    dy = (a[0]-b[0])*110574; dx = (a[1]-b[1])*111320*math.cos(math.radians(a[0])); return math.hypot(dx, dy)
pts = []
for e in d['elements']:
    t = e.get('tags', {}); name = t.get('name', '').strip()
    if not name: continue
    c = e.get('center') or ({'lat': e['lat'], 'lon': e['lon']} if 'lat' in e else None)
    if not c: continue
    b = e.get('bounds')
    k = kind(t)
    # sem Wikidata, só o que é "achado" de verdade
    wd = t.get('wikidata')
    if not wd and k not in ('MUSEU', 'GALERIA', 'MIRANTE', 'ARTE', 'MONUMENTO', 'MEMORIAL', 'HISTORICO', 'ATRACAO'): continue
    p = {'id': e['type'][0] + str(e['id']), 'n': name, 'k': k, 'l': [round(c['lat'], 6), round(c['lon'], 6)]}
    if b:
        # meia-largura da área em metros (para check-in em parque/estádio), limitada
        hh = (b['maxlat']-b['minlat'])/2*110574; hw = (b['maxlon']-b['minlon'])/2*111320*math.cos(math.radians(c['lat']))
        r = int(min(600, max(hh, hw)))
        if r > 40: p['r'] = r
    if 'r' not in p and k in ('PARQUE', 'ESTADIO', 'JARDIM'): p['r'] = 150  # área sem contorno: folga padrão
    if wd: p['wd'] = wd
    if t.get('wikipedia'): p['wp'] = t['wikipedia']
    pts.append(p)
# junta duplicados: mesmo nome a menos de 200 m; fica o com Wikidata, depois o maior
pts.sort(key=lambda p: (0 if 'wd' in p else 1, -p.get('r', 0)))
kept = []
for p in pts:
    if any(q['n'].lower() == p['n'].lower() and dist(q['l'], p['l']) < 200 for q in kept): continue
    kept.append(p)
kept.sort(key=lambda p: p['n'])
json.dump({'v': 1, 'city': 'São Paulo', 'osm': 3600298285, 'source': '© OpenStreetMap contributors (ODbL)', 'points': kept},
          open(out, 'w'), ensure_ascii=False, separators=(',', ':'))
c = collections.Counter(p['k'] for p in kept)
print(len(pts), '->', len(kept), 'wd', sum('wd' in p for p in kept), c.most_common())
