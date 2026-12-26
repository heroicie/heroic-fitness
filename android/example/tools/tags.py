"""Writes src/main/assets/tags.json: the equipment of every exercise, read from its clip and its name,
then overridden by the hand-reviewed tools/curated.json, which also lists the extra kit and areas.

Output: {"kits": [...], "areas": [...], "extras": [...], "exercises": {id: {"kit", "extras"?, "area"?, "hold"?}}}
Kit names are BODYWEIGHT, WEIGHTS, BANDS, BARBELL, MACHINE, STRETCH or one of "kits".

Run from android/example: python3 tools/tags.py
"""
import json, os, re, struct

DATA = os.path.join(os.path.dirname(__file__), '..', '..', '..', 'data')
CURATED = os.path.join(os.path.dirname(__file__), 'curated.json')
OUT = os.path.join(os.path.dirname(__file__), '..', 'src', 'main', 'assets', 'tags.json')

def header(id):
    b = open(os.path.join(DATA, 'clips', f'{id}-male.bin'), 'rb').read()
    start = struct.unpack('<I', b[4:8])[0]
    return json.loads(b[8:start].decode().strip())

def has(name, *words):
    return any(re.search(r'\b' + w + r'\b', name, re.I) for w in words)

def classify(e):
    h = header(e['id'])
    name = e['name']
    prop = h.get('prop') or ''
    pieces = [p[0] for p in h.get('pieces', [])] + (h.get('rigid') or [])
    machines = [p for p in pieces if p.startswith('gym-') and 'bench' not in p and p != 'gym-power-rack']
    bench = any('bench' in p for p in pieces) or has(name, 'bench', 'incline', 'decline', 'preacher')
    banded = e['set'] == 'p_straps' or has(name, 'band', 'banded', 'resistance', 'suspension', 'trx', 'towel')
    if e['set'] == 'q_mobility' or has(name, 'stretch', 'stretches', 'mobility', 'yoga', 'pose', 'circles', 'swings', 'jefferson curl'):
        kind = 'stretch'
    elif machines or not banded and has(name, 'cable', 'machine', 'smith', 'pulldown', 'leg press', 'treadmill', 'rower', 'sled', 'stair climber', 'air bike'):
        kind = 'machine'
    elif prop.startswith('bar') or prop in ('ez', 'trapbar', 'cambered') or has(name, 'barbell', 'ez', 'ez-bar', 'trap bar', 'landmine'):
        kind = 'barbell'
    elif prop or has(name, 'dumbbell', 'dumbbells', 'kettlebell', 'plate', 'medicine ball', 'med ball'):
        kind = 'weights'
    elif banded:
        kind = 'bands'
    else:
        kind = 'bodyweight'
    tags = {'kind': kind}
    if bench and kind not in ('machine', 'stretch'):
        tags['bench'] = True
    if kind == 'bodyweight' and has(name, 'pull up', 'pull-up', 'pullup', 'chin up', 'chin-up', 'chinup', 'hanging', 'muscle up', 'toes to bar', 'toes-to-bar', 'dip', 'dips', 'parallel bar', 'captain'):
        tags['bar'] = True
    if kind == 'stretch':
        tags['hold'] = True
    return tags

BUILT_IN = ['BODYWEIGHT', 'WEIGHTS', 'BANDS', 'BARBELL', 'MACHINE', 'STRETCH']
AREAS = ['LEGS', 'CHEST', 'BACK', 'GLUTES', 'SHOULDERS', 'ARMS', 'CORE']

def final(t, edit, curated):
    """The worked-out tags in the app's shape, with the reviewed edit on top."""
    out = {'kit': t['kind'].upper()}
    extras = (['Bench'] if t.get('bench') else []) + (['Pull-up bar'] if t.get('bar') else [])
    if 'kit' in edit:
        out['kit'] = edit['kit']
    if 'extras' in edit:
        extras = edit['extras']
    if extras:
        out['extras'] = extras
    if 'area' in edit:
        out['area'] = edit['area']
    # Stretches are held for time; a reviewed kit decides.
    if out['kit'] == 'STRETCH':
        out['hold'] = True
    assert out['kit'] in BUILT_IN + curated['kits'], (out, 'unknown kit')
    assert 'area' not in out or out['area'] in AREAS + curated['areas'], (out, 'unknown area')
    assert all(x in ['Bench', 'Pull-up bar'] + curated['extras'] for x in extras), (out, 'unknown extra')
    return out

catalog = json.load(open(os.path.join(DATA, 'catalog.json')))
curated = json.load(open(CURATED))
ids = {e['id'] for e in catalog}
assert not set(curated['exercises']) - ids, ('not in the catalog', set(curated['exercises']) - ids)
worked = {e['id']: classify(e) for e in catalog}
tags = {id: final(t, curated['exercises'].get(id, {}), curated) for id, t in worked.items()}
os.makedirs(os.path.dirname(OUT), exist_ok=True)
json.dump({'kits': curated['kits'], 'areas': curated['areas'], 'extras': curated['extras'], 'exercises': tags},
          open(OUT, 'w'), separators=(',', ':'), sort_keys=True, ensure_ascii=False)

if __name__ == '__main__':
    from collections import Counter
    print(Counter(t['kit'] for t in tags.values()))
    print(Counter(x for t in tags.values() for x in t.get('extras', [])), Counter(t['area'] for t in tags.values() if 'area' in t))
