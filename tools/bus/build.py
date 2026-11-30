#!/usr/bin/env python3
"""
Gera o pacote de ônibus de uma cidade a partir de um GTFS (pasta descompactada).

Uso: python3 tools/bus/build.py <pasta-gtfs> <saida.json> --city "São Paulo" --source "SPTrans (GTFS)"

Linhas metropolitanas (ARTESP, antiga EMTU), só as da Grande São Paulo e com nomes legíveis:
    python3 tools/bus/build.py <pasta-gtfs-artesp> app/src/main/assets/bus/artesp-rmsp.json \
        --city "São Paulo" --source "ARTESP (GTFS, CC BY 4.0)" \
        --bbox -24.07,-47.22,-23.18,-45.69 --id-prefix artesp: --titlecase

O pacote tem só o que o app usa: os pontos que recebem ônibus e, para cada viagem-padrão
(linha + sentido), a sequência de pontos e o desenho simplificado do caminho. O desenho
vai como polyline do Google (precisão 1e5) e, para cada ponto da sequência, o índice do
vértice onde começa o pedaço do desenho mais perto dele, para recortar os trechos entre pontos.
"""
import argparse, csv, json, math, os, re, sys
from datetime import date

LAT0 = -23.55
M_LAT = 110_574.0
M_LON = 111_320.0 * math.cos(math.radians(LAT0))
SIMPLIFY_M = 5.0


# palavras que o GTFS da ARTESP traz sem acento, todas em maiúsculas
ACCENTS = {
    'sao': 'São', 'rodoviario': 'Rodoviário', 'metro': 'Metrô', 'andre': 'André', 'magalhaes': 'Magalhães',
    'parnaiba': 'Parnaíba', 'armenia': 'Armênia', 'sumare': 'Sumaré', 'carapicuiba': 'Carapicuíba', 'jose': 'José',
    'taubate': 'Taubaté', 'hortolandia': 'Hortolândia', 'estacao': 'Estação', 'aruja': 'Arujá', 'sonia': 'Sônia',
    'barbara': 'Bárbara', 'taboao': 'Taboão', 'tiete': 'Tietê', 'ribeirao': 'Ribeirão', 'joao': 'João',
    'sacoma': 'Sacomã', 'capao': 'Capão', 'cubatao': 'Cubatão', 'poa': 'Poá', 'guaratingueta': 'Guaratinguetá',
    'paulinia': 'Paulínia', 'maua': 'Mauá', 'tatui': 'Tatuí', 'jacarei': 'Jacareí', 'conceicao': 'Conceição',
    'ipiranga': 'Ipiranga', 'gloria': 'Glória', 'tamanduatei': 'Tamanduateí', 'jabaquara': 'Jabaquara',
    'antonio': 'Antônio', 'sebastiao': 'Sebastião', 'cotia': 'Cotia', 'itaim': 'Itaim', 'aguas': 'Águas',
    'uniao': 'União', 'esperanca': 'Esperança', 'alianca': 'Aliança', 'santissimo': 'Santíssimo', 'aclimacao': 'Aclimação',
    'anhangabau': 'Anhangabaú', 'bras': 'Brás', 'tucuruvi': 'Tucuruvi', 'luz': 'Luz', 'praca': 'Praça',
    'republica': 'República', 'butanta': 'Butantã', 'ferrazopolis': 'Ferrazópolis', 'glicerio': 'Glicério',
    'jandira': 'Jandira', 'itaquera': 'Itaquera', 'suica': 'Suíça', 'vitoria': 'Vitória', 'paraiso': 'Paraíso',
}
SMALL = {'de', 'do', 'da', 'dos', 'das', 'e'}
KEEP = {'CPTM', 'II', 'III', 'IV', 'KM', 'BRT', 'SP', 'ABC', 'EMTU', 'VLT', 'USP'}


def title(name):
    """'SAO CAETANO DO SUL (TERMINAL RODOVIARIO)' -> 'São Caetano do Sul (Terminal Rodoviário)'."""
    out, first = [], True
    for tok in re.split(r"([A-Za-zÀ-ÿ]+)", name.strip()):
        if not tok or not tok[0].isalpha():
            out.append(tok)
            continue
        low = tok.lower()
        if tok in KEEP:
            out.append(tok)
        elif low in SMALL and not first:
            out.append(low)
        else:
            out.append(ACCENTS.get(low, low.capitalize()))
        first = False
    return ''.join(out)


def rows(path):
    with open(path, encoding='utf-8-sig', newline='') as f:
        yield from csv.DictReader(f)


def xy(lat, lon):
    return lon * M_LON, lat * M_LAT


def seg_dist(p, a, b):
    (px, py), (ax, ay), (bx, by) = p, a, b
    dx, dy = bx - ax, by - ay
    l2 = dx * dx + dy * dy
    t = 0.0 if l2 == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / l2))
    return math.hypot(px - (ax + t * dx), py - (ay + t * dy))


def simplify(pts, tol):
    """Douglas-Peucker iterativo em metros."""
    if len(pts) < 3:
        return list(range(len(pts)))
    P = [xy(*p) for p in pts]
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        i, j = stack.pop()
        best, idx = 0.0, -1
        for k in range(i + 1, j):
            d = seg_dist(P[k], P[i], P[j])
            if d > best:
                best, idx = d, k
        if best > tol:
            keep[idx] = True
            stack += [(i, idx), (idx, j)]
    return [k for k, v in enumerate(keep) if v]


def encode(pts):
    out, plat, plon = [], 0, 0
    for lat, lon in pts:
        ilat, ilon = round(lat * 1e5), round(lon * 1e5)
        for v in (ilat - plat, ilon - plon):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 0x20:
                out.append(chr((0x20 | (v & 0x1f)) + 63))
                v >>= 5
            out.append(chr(v + 63))
        plat, plon = ilat, ilon
    return ''.join(out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('gtfs'); ap.add_argument('out')
    ap.add_argument('--city', required=True); ap.add_argument('--source', required=True)
    ap.add_argument('--bbox', help='sul,oeste,norte,leste: só linhas com algum ponto dentro')
    ap.add_argument('--id-prefix', default='', help='prefixo dos ids das viagens-padrão')
    ap.add_argument('--titlecase', action='store_true', help='nomes em maiúsculas sem acento viram legíveis')
    a = ap.parse_args()
    g = lambda n: os.path.join(a.gtfs, n)
    nice = title if a.titlecase else str.strip

    routes = {r['route_id']: r for r in rows(g('routes.txt')) if r.get('route_type', '3').strip() == '3'}
    # uma viagem por linha + sentido + desenho: o GTFS da SPTrans já vem assim (usa frequências),
    # o da ARTESP tem uma viagem por horário; fica a de dia útil de menor id
    pick = {}
    for t in rows(g('trips.txt')):
        if t['route_id'] not in routes:
            continue
        key = (t['route_id'], t.get('direction_id', ''), t['shape_id'])
        rank = (t.get('service_id', '') != 'WD', t['trip_id'])
        if key not in pick or rank < pick[key][0]:
            pick[key] = (rank, t)
    trips = {t['trip_id']: t for _, t in pick.values()}
    seq = {}
    for st in rows(g('stop_times.txt')):
        if st['trip_id'] in trips:
            seq.setdefault(st['trip_id'], []).append((int(st['stop_sequence']), st['stop_id']))
    shapes = {}
    want = {t['shape_id'] for t in trips.values()}
    for s in rows(g('shapes.txt')):
        if s['shape_id'] in want:
            shapes.setdefault(s['shape_id'], []).append((int(s['shape_pt_sequence']), float(s['shape_pt_lat']), float(s['shape_pt_lon'])))
    stops_all = {s['stop_id']: s for s in rows(g('stops.txt'))}
    if a.bbox:
        so, we, no, ea = map(float, a.bbox.split(','))
        inside = lambda sid: so <= float(stops_all[sid]['stop_lat']) <= no and we <= float(stops_all[sid]['stop_lon']) <= ea
        keep_routes = {trips[tid]['route_id'] for tid, sq in seq.items() if any(sid in stops_all and inside(sid) for _, sid in sq)}
        trips = {tid: t for tid, t in trips.items() if t['route_id'] in keep_routes}
    seen = set()

    used, lines = {}, []
    stop_list = []
    def stop_idx(sid):
        if sid not in used:
            s = stops_all[sid]
            used[sid] = len(stop_list)
            stop_list.append([a.id_prefix + sid, s['stop_name'].strip(), round(float(s['stop_lat']), 6), round(float(s['stop_lon']), 6)])
        return used[sid]

    for tid in sorted(trips):
        t = trips[tid]; r = routes[t['route_id']]
        sids = [sid for _, sid in sorted(seq.get(tid, [])) if sid in stops_all]
        shp = [(la, lo) for _, la, lo in sorted(shapes.get(t['shape_id'], []))]
        if len(sids) < 2 or len(shp) < 2:
            continue
        same = (t['route_id'], tuple(sids), t['shape_id'])
        if same in seen:
            continue
        seen.add(same)
        keep = simplify(shp, SIMPLIFY_M)
        poly = [shp[k] for k in keep]
        P = [xy(*p) for p in poly]
        # trecho do desenho de cada ponto (k = vértice onde o trecho começa), sempre para frente:
        # programação dinâmica que minimiza a soma das distâncias com k crescente, para linhas
        # que passam duas vezes perto do mesmo lugar (ida e volta na mesma avenida, laços)
        m = len(P) - 1
        Q = [xy(float(stops_all[sid]['stop_lat']), float(stops_all[sid]['stop_lon'])) for sid in sids]
        prev_cost, back = None, []
        for i, q in enumerate(Q):
            d = [seg_dist(q, P[k], P[k + 1]) for k in range(m)]
            if prev_cost is None:
                cost = d; arg = list(range(m))
            else:
                best, bk = float('inf'), 0
                cost, arg = [0.0] * m, [0] * m
                for k in range(m):
                    if prev_cost[k] < best:
                        best, bk = prev_cost[k], k
                    cost[k] = d[k] + best; arg[k] = bk
            back.append(arg); prev_cost = cost
        k = min(range(m), key=lambda j: prev_cost[j])
        k_of = [0] * len(Q)
        for i in range(len(Q) - 1, -1, -1):
            k_of[i] = k
            k = back[i][k]
        lines.append({
            'id': a.id_prefix + tid, 'c': r['route_short_name'], 'n': nice(r['route_long_name']),
            'h': nice(t.get('trip_headsign', '')), 'col': r.get('route_color', ''),
            's': [stop_idx(sid) for sid in sids], 'k': k_of, 'p': encode(poly),
        })

    out = {'v': 1, 'city': a.city, 'source': a.source, 'built': date.today().isoformat(), 'stops': stop_list, 'lines': lines}
    with open(a.out, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
    print(f'{len(stop_list)} pontos, {len(lines)} viagens-padrão, {os.path.getsize(a.out) / 1e6:.2f} MB', file=sys.stderr)


if __name__ == '__main__':
    main()
