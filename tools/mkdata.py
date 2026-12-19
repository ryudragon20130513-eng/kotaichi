"""アプリ用のデータを作る。技パッチのあとはこれをもう一回動かすだけ。
使うもの: PvPoke(GitHub) の gamemaster / moves / rankings、PokeMiners の game master、PokeAPI の日本語名"""
import json, csv, sys, os, urllib.request, re
D = sys.argv[1] if len(sys.argv) > 1 else 'src'
OUT = sys.argv[2] if len(sys.argv) > 2 else 'app/src/main/assets'
def load(name): return json.load(open(os.path.join(D, name), encoding='utf-8'))
gm = load('gm.json'); mv = load('moves.json'); gml = load('gm_latest.json')
rk = {c: load('rk%d.json' % c) for c in (1500, 2500, 10000)}
TYPES = 'normal fire water grass electric ice fighting poison ground flying psychic bug rock ghost dragon dark steel fairy'.split()
# ---- 日本語の技名 ----
ids = {r['identifier']: r['id'] for r in csv.DictReader(open(os.path.join(D, 'pm_moves.csv'), encoding='utf-8'))}
ja = {}
for r in csv.DictReader(open(os.path.join(D, 'move_names.csv'), encoding='utf-8')):
    if r['local_language_id'] == '1': ja[r['move_id']] = r['name']
TJA = dict(zip(TYPES, 'ノーマル ほのお みず くさ でんき こおり かくとう どく じめん ひこう エスパー むし いわ ゴースト ドラゴン あく はがね フェアリー'.split()))
def jname(mid, mtype):
    base = mid
    plus = base.endswith('_PLUS')
    if plus: base = base[:-5]
    for pre, add in (('HIDDEN_POWER_', 'HIDDEN_POWER'), ('WEATHER_BALL_', 'WEATHER_BALL'), ('TECHNO_BLAST_', 'TECHNO_BLAST'), ('AURA_WHEEL_', 'AURA_WHEEL'), ('GULP_MISSILE_', 'GULP_MISSILE')):
        if base.startswith(pre): base = add
    base = re.sub(r'_(BLASTOISE)$', '', base).replace('WATER_GUN_FAST', 'WATER_GUN').replace('AEGISLASH_CHARGE_', '')
    if base == 'SUPER_POWER': base = 'SUPERPOWER'
    ident = base.lower().replace('_', '-')
    n = ja.get(ids.get(ident, ''), None) or mid.replace('_', ' ').title()
    if mid.startswith(('HIDDEN_POWER_', 'WEATHER_BALL_', 'TECHNO_BLAST_')): n += '(' + TJA.get(mtype, mtype) + ')'
    if plus: n += '＋'
    return n
# ---- レイド用の数字 ----
pve = {}
for x in gml:
    ms = x.get('data', {}).get('moveSettings')
    if not ms: continue
    mid = str(ms.get('movementId', '')).replace('_FAST', '')
    pve[mid] = ms
moves = []; midx = {}
for m in mv:
    if m['moveId'] in ('TRANSFORM',): pass
    fast = m.get('energyGain', 0) > 0 or m.get('energy', 0) == 0
    b = m.get('buffs') or [0, 0]
    bs = m.get('buffsSelf') or [0, 0]; bo = m.get('buffsOpponent') or [0, 0]
    tgt = m.get('buffTarget')
    if tgt == 'self': bs = b
    elif tgt == 'opponent': bo = b
    ch = float(m.get('buffApplyChance', 0) or 0)
    p = pve.get(m['moveId'])
    pv = [round(float(p.get('power', 0) or 0), 1), int(p.get('durationMs', 0)), int(p.get('energyDelta', 0) or 0), int(p.get('damageWindowStartMs', 0) or 0)] if p else [0, 0, 0, 0]
    midx[m['moveId']] = len(moves)
    moves.append([m['moveId'], jname(m['moveId'], m['type']), TYPES.index(m['type']) if m['type'] in TYPES else 0,
                  1 if fast else 0, m.get('power', 0), m.get('energyGain', 0) if fast else m.get('energy', 0), m.get('turns', 1),
                  [bs[0], bs[1], bo[0], bo[1], ch], pv])
# ---- ポケモンごとの技とタイプ（data.json と同じならび） ----
keep = [p for p in gm if p.get('released') and 'shadow' not in p['speciesId'].split('_') and '_mega' not in p['speciesId'] and 'primal' not in p['speciesId']
        and not p['speciesId'].endswith('_xl') and 'duplicate' not in (p.get('tags') or [])]
rec = {c: {r['speciesId']: r.get('moveset', []) for r in rk[c]} for c in rk}
extra = []
for p in keep:
    t = [TYPES.index(x) for x in p['types'] if x in TYPES]
    fm = [midx[x] for x in p.get('fastMoves', []) if x in midx]
    cm = [midx[x] for x in p.get('chargedMoves', []) + (p.get('eliteMoves') or []) if x in midx and moves[midx[x]][3] == 0]
    r = []
    for c in (1500, 2500, 10000):
        s = rec[c].get(p['speciesId']) or rec[c].get(p['speciesId'] + '_shadow') or []
        r.append([midx[x] for x in s if x in midx])
    tags = p.get('tags') or []
    flags = sum(b for name, b in (('legendary', 1), ('mythical', 2), ('ultrabeast', 4), ('regional', 8), ('untradeable', 16), ('starter', 32)) if name in tags)
    extra.append([t, fm, sorted(set(cm), key=cm.index), r[0], r[1], r[2], flags])
json.dump(moves, open(os.path.join(OUT, 'moves.json'), 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
json.dump(extra, open(os.path.join(OUT, 'monextra.json'), 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
print('moves', len(moves), 'pokemon', len(extra))
