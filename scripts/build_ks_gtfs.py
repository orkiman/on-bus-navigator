#!/usr/bin/env python3
"""Build a compact offline slice from the official Israel static GTFS ZIP."""
import argparse, csv, datetime as dt, gzip, hashlib, io, json, math, re, zipfile
from collections import defaultdict
from pathlib import Path

URL = 'https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip'
CITY = re.compile(r'\bעיר:\s*כפר סבא(?:\s|$)')
X, Y = 94_180.0, 111_320.0


def build(archive, output):
    z = zipfile.ZipFile(archive)
    def rows(name):
        return csv.DictReader(io.TextIOWrapper(z.open(name + '.txt'), encoding='utf-8-sig', newline=''))
    routes = {r['route_id']: r for r in rows('routes') if r['route_type'] == '3'}
    agencies = {a['agency_id']: a['agency_name'] for a in rows('agency')}
    stops = {s['stop_id']: s for s in rows('stops')}
    city = {k for k, s in stops.items() if CITY.search(s['stop_desc'])}
    assert len(city) >= 100, 'Kfar Saba stop tags not found'
    def coords(row, name):
        return round(float(row[name + '_lat']), 6), round(float(row[name + '_lon']), 6)
    # Broad geographic prefilter only. Every retained variant must serve a tagged city stop.
    eligible = set()
    for p in rows('shapes'):
        if 32.157 <= float(p['shape_pt_lat']) <= 32.203 and 34.885 <= float(p['shape_pt_lon']) <= 34.957:
            eligible.add(p['shape_id'])
    trips = {r['trip_id']: r for r in rows('trips') if r['route_id'] in routes and r['shape_id'] in eligible}
    calls = defaultdict(list)
    for r in rows('stop_times'):
        tid = r['trip_id']
        if tid in trips:
            calls[tid].append((int(r['stop_sequence']), r['stop_id']))
    patterns = set()
    for tid, entries in calls.items():
        ordered = tuple(k for _, k in sorted(entries))
        if len(ordered) < 2 or not city.intersection(ordered):
            continue
        t = trips[tid]
        patterns.add((t['route_id'], t['shape_id'], t['direction_id'], t['trip_headsign'], ordered))
    need = {p[1] for p in patterns}
    shapes = defaultdict(list)
    for p in rows('shapes'):
        if p['shape_id'] in need:
            shapes[p['shape_id']].append((int(p['shape_pt_sequence']), coords(p, 'shape_pt')))
    def project(points, stopkeys):
        lengths = [0.0]
        for a,b in zip(points,points[1:]):
            lengths.append(lengths[-1]+math.hypot((a[1]-b[1])*X,(a[0]-b[0])*Y))
        out, previous = [], -1e-5
        for sid in stopkeys:
            s = stops[sid]; lat,lon = coords(s,'stop')
            best = (float('inf'),0)
            for i,(a,b) in enumerate(zip(points,points[1:])):
                end=lengths[i+1]; d=end-lengths[i]
                if end < previous or d < 0.001: continue
                ax,ay=(a[1]-lon)*X,(a[0]-lat)*Y
                dx,dy=(b[1]-a[1])*X,(b[0]-a[0])*Y
                t=max(0,(previous-lengths[i])/d,min(1,-(ax*dx+ay*dy)/(d*d)))
                if t>1: continue
                off=math.hypot(ax+dx*t,ay+dy*t)
                if off < best[0]: best = off,lengths[i]+d*t
            if best[0]>115: return None
            previous=best[1]+0.001
            out.append([s['stop_code'],s['stop_name'],round(best[1])])
        return out
    date_ranges=[]
    for c in rows('calendar'):
        date_ranges.extend([c['start_date'], c['end_date']])
    if 'calendar_dates.txt' in z.namelist():
        date_ranges.extend(c['date'] for c in rows('calendar_dates'))
    iso = lambda d: dt.datetime.strptime(d,'%Y%m%d').date().isoformat()
    data={'source':URL, 'snapshot':dt.date(*z.getinfo('trips.txt').date_time[:3]).isoformat(),
          'first':iso(min(date_ranges)), 'last':iso(max(date_ranges)), 'sha256':hashlib.sha256(Path(archive).read_bytes()).hexdigest(),
          'shapes':{}, 'patterns':[]}
    rejected = 0
    for route,shape,direction,head,stopkeys in sorted(patterns):
        points = [p for _,p in sorted(shapes[shape])]
        if len(points)<2: continue
        calls_on_shape=project(points,stopkeys)
        if calls_on_shape is None:
            rejected+=1; continue
        r=routes[route]
        dest = head.replace('_',' · ').strip() or stops[stopkeys[-1]]['stop_name']
        data['shapes'][shape] = [[round(lat*1e6),round(lon*1e6)] for lat,lon in points]
        data['patterns'].append([route,shape,r['route_short_name'],direction,dest,agencies.get(r['agency_id'],''),calls_on_shape])
    assert len(data['patterns']) >= 20, 'Unexpectedly small dataset'
    assert len({p[2] for p in data['patterns']}) >= 10
    Path(output).parent.mkdir(parents=True,exist_ok=True)
    payload = (json.dumps(data,ensure_ascii=False,separators=(',',':'))+'\n').encode('utf-8')
    Path(output).write_bytes(gzip.compress(payload, mtime=0))
    print(f"{data['snapshot']}: {len(data['patterns'])} patterns, {len(data['shapes'])} shapes, {len({p[2] for p in data['patterns']})} line numbers, {rejected} patterns rejected; {data['first']} to {data['last']}")


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('archive'); p.add_argument('output'); a=p.parse_args()
    build(a.archive,a.output)
