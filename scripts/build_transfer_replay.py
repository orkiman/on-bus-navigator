#!/usr/bin/env python3
"""Extract one dated, same-stop timetable replay (not live) from the verified static ZIP."""
import csv, datetime as dt, hashlib, io, json, sys, zipfile
from collections import defaultdict
from pathlib import Path

DAY = dt.date(2026, 12, 20)
SOURCE_SHA = 'ef0116501c935e121c3254f3050295d79a5274da3127347fca39b2e94581948c'

def build(archive):
    with open(archive, 'rb') as f:
        h = hashlib.sha256()
        for block in iter(lambda: f.read(1024 * 1024), b''): h.update(block)
        assert h.hexdigest() == SOURCE_SHA, 'Replay requires the dated snapshot'
    z = zipfile.ZipFile(archive)
    def rows(name):
        return csv.DictReader(io.TextIOWrapper(z.open(name + '.txt'), encoding='utf-8-sig', newline=''))
    ymd = DAY.strftime('%Y%m%d')
    day = DAY.strftime('%A').lower()
    service = {r['service_id'] for r in rows('calendar') if r['start_date'] <= ymd <= r['end_date'] and r[day]=='1'}
    if 'calendar_dates.txt' in z.namelist():
        for r in rows('calendar_dates'):
            if r['date'] != ymd: continue
            if r['exception_type']=='1': service.add(r['service_id'])
            elif r['exception_type']=='2': service.discard(r['service_id'])
    trips = {r['trip_id']:r for r in rows('trips') if r['route_id'] in ('16812','7924') and r['service_id'] in service}
    calls = defaultdict(dict)
    stops = {r['stop_id']:r for r in rows('stops')}
    codes = {'39822','37030'}
    # Keep one distinct destination on the 29 that is not served by the inbound 15.
    destination = 'השונית/יורדי ים'
    keys = {i for i,r in stops.items() if r['stop_code'] in codes or r['stop_name']==destination}
    for r in rows('stop_times'):
        if r['trip_id'] in trips and r['stop_id'] in keys:
            calls[r['trip_id']][stops[r['stop_id']]['stop_code']] = r
    def seconds(t):
        h,m,s=map(int,t.split(':')); return h*3600+m*60+s
    def pack(r):
        s = stops[r['stop_id']]
        return {'stopId': r['stop_id'], 'code':s['stop_code'], 'name':s['stop_name'], 'sequence':int(r['stop_sequence']),
                'arrival':seconds(r['arrival_time']), 'departure':seconds(r['departure_time'])}
    inbounds=[]; outbounds=[]
    for tid, t in trips.items():
        here = calls[tid].get('37030')
        if here is None: continue
        if t['route_id']=='16812' and t['shape_id']=='141895' and here['drop_off_type']=='0':
            before = calls[tid].get('39822')
            if before is not None and before['pickup_type']=='0' and int(before['stop_sequence'])<int(here['stop_sequence']):
                inbounds.append((tid,t,before,here))
        if t['route_id']=='7924' and here['pickup_type']=='0':
            afters = [r for r in calls[tid].values() if stops[r['stop_id']]['stop_name']==destination and int(r['stop_sequence'])>int(here['stop_sequence']) and r['drop_off_type']=='0']
            if afters: outbounds.append((tid,t,here,min(afters,key=lambda x:int(x['stop_sequence']))))
    candidates=[]
    for i in inbounds:
        for o in outbounds:
            if i[3]['stop_id']!=o[2]['stop_id']: continue
            arrive=seconds(i[3]['arrival_time']); gap=seconds(o[2]['departure_time'])-arrive
            if 18*3600 <= arrive < 22*3600 and 360 <= gap <= 840:
                candidates.append((abs(arrive-20*3600),gap, i,o))
    _, _, i,o = min(candidates,key=lambda x:(x[0],x[1],x[2][0],x[3][0]))
    def trip(row, line):
        tid,t,start,end=row
        return {'tripId':tid,'routeId':t['route_id'],'line':line,'headsign':t['trip_headsign'].replace('_',' · '),
                'origin':pack(start),'destination':pack(end)}
    return {'serviceDate':DAY.isoformat(),'snapshot':'2026-12-19','zipSha256':SOURCE_SHA, 'allowanceSeconds':180,
            'inbound':trip(i,'15'),'outbound':trip(o,'29')}

if __name__ == '__main__':
    Path(sys.argv[2]).write_text(json.dumps(build(sys.argv[1]),ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
