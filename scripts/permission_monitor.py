"""Read-only, bounded sampling for the local permission soak test.

No heap dumps, forced GC, credentials, SQL text, raw thread dumps or result rows
are persisted. Metadata pool values are snapshots, not peak utilization.
"""
import json
import math
import os
import re
import subprocess
import threading
import time


def jstat_values(output):
    lines=[line.split() for line in output.strip().splitlines() if line.strip()]
    if len(lines)<2 or len(lines[-2])!=len(lines[-1]):
        raise ValueError('jstat format')
    values=dict(zip(lines[-2],lines[-1]))
    result={key:float(values[key]) for key in
            ('Timestamp','EU','OU','OC','MU','YGC','YGCT','FGC','FGCT','GCT')}
    if not all(math.isfinite(v) and v>=0 for v in result.values()):
        raise ValueError('invalid GC values')
    return result


def numeric_pool(value):
    keys=('active','idle','total','waiting','maximum')
    if not isinstance(value,dict) or not all(
            isinstance(value.get(k),int) and not isinstance(value[k],bool) and value[k]>=0
            for k in keys):
        raise ValueError('metadata pool unavailable')
    return {k:value[k] for k in keys}


def process_values(pid):
    with open('/proc/{}/stat'.format(pid)) as f:
        stat=f.read().rsplit(')',1)[1].split()
    with open('/proc/{}/status'.format(pid)) as f:
        fields=dict(line.split(':',1) for line in f if ':' in line)
    return {'start_ticks':int(stat[19]),'cpu_ticks':int(stat[11])+int(stat[12]),
            'rss_kib':int(fields['VmRSS'].split()[0]),'threads':int(fields['Threads'].strip())}


def percentile(values,p):
    if not values:return None
    return sorted(values)[max(0,math.ceil(len(values)*p)-1)]


class Monitor:
    def __init__(self,pid,api,admin,report_id):
        self.pid=pid
        self.api=api
        self.admin=admin
        self.report_id=str(report_id)
        self.samples=[]
        self.errors=0
        self.stop=threading.Event()
        self.worker=None
        self.origin=None
        self.started=time.monotonic()
        self.from_ms=int(time.time()*1000)

    def command(self,args):
        env=dict(os.environ,LC_ALL='C')
        return subprocess.check_output(args,stderr=subprocess.DEVNULL,
                                       timeout=10,env=env).decode('ascii',errors='replace')

    def sample(self,phase,threads=False):
        sample={'phase':phase,'elapsed_s':round(time.monotonic()-self.started,1)}
        try:
            proc=process_values(self.pid)
            if self.origin is None:self.origin=proc['start_ticks']
            if self.origin!=proc['start_ticks']:raise ValueError('PID changed')
            sample['proc']=proc
            sample['gc']=jstat_values(self.command(['jstat','-gc','-t',str(self.pid),'1','1']))
            if threads:
                dump=self.command(['jcmd',str(self.pid),'Thread.print'])
                sample['batch_threads']=len(re.findall(r'^"chart-batch-\d+"',dump,re.M))
        except (OSError,ValueError,KeyError,IndexError,subprocess.SubprocessError):
            self.errors+=1
            sample['jvm_unavailable']=True
        try:
            now=int(time.time()*1000)
            r=self.api.request('community/performance/search',
                               {'kind':'POOL','from':now-60000,'to':now+1,'size':1},self.admin)
            if not r.ok or not isinstance(r.data,dict) or not r.data.get('available'):
                raise ValueError('monitor unavailable')
            sample['metadata_pool']=numeric_pool(r.data.get('metadataPool'))
            sample['monitor_pending']=int(r.data.get('pending',0))
            sample['monitor_dropped']=int(r.data.get('dropped',0))
        except (ValueError,TypeError,KeyError,OSError):
            self.errors+=1
            sample['pool_unavailable']=True
        self.samples.append(sample)
        print('MONITOR SAMPLE '+json.dumps(sample,sort_keys=True),flush=True)

    def start(self):
        self.sample('before',True)
        def run():
            count=0
            while not self.stop.wait(15):
                count+=1
                self.sample('during',count%4==0)
        self.worker=threading.Thread(target=run,name='permission-monitor',daemon=True)
        self.worker.start()

    def finish(self,timings):
        self.stop.set()
        if self.worker:self.worker.join()
        self.sample('after',True)
        gc=[s['gc'] for s in self.samples if 'gc' in s]
        proc=[s['proc'] for s in self.samples if 'proc' in s]
        pools=[s['metadata_pool'] for s in self.samples if 'metadata_pool' in s]
        batch=[s['batch_threads'] for s in self.samples if 'batch_threads' in s]
        result={'samples':len(self.samples),'errors':self.errors,
                'query_p50_ms':percentile(timings,.5),'query_p95_ms':percentile(timings,.95),
                'query_p99_ms':percentile(timings,.99)}
        if len(gc)>=2:
            result.update(old_before_kib=gc[0]['OU'],old_after_kib=gc[-1]['OU'],
                          old_max_kib=max(x['OU'] for x in gc),
                          full_gc_delta=gc[-1]['FGC']-gc[0]['FGC'],
                          gc_seconds_delta=round(gc[-1]['GCT']-gc[0]['GCT'],3))
        if len(proc)>=2:
            result.update(rss_before_kib=proc[0]['rss_kib'],rss_after_kib=proc[-1]['rss_kib'],
                          rss_max_kib=max(x['rss_kib'] for x in proc),
                          threads_before=proc[0]['threads'],threads_after=proc[-1]['threads'],
                          threads_max=max(x['threads'] for x in proc))
        if pools:
            result.update(metadata_waiting_max=max(x['waiting'] for x in pools),
                          metadata_active_max=max(x['active'] for x in pools),
                          metadata_maximum=pools[-1]['maximum'])
        if batch:
            result.update(batch_threads_before=batch[0],batch_threads_after=batch[-1],
                          batch_threads_max=max(batch))
        if len(proc)>=2 and len(self.samples)>=2:
            duration=self.samples[-1]['elapsed_s']-self.samples[0]['elapsed_s']
            if duration>0 and all(x['start_ticks']==proc[0]['start_ticks'] for x in proc):
                result['cpu_mean_pct_one_core']=round(
                    100*(proc[-1]['cpu_ticks']-proc[0]['cpu_ticks'])/os.sysconf('SC_CLK_TCK')/duration,1)
        # Existing telemetry can include SQL bodies; keep only numeric timings for this
        # disposable report. This is a bounded sample, not an exhaustive SQL trace.
        try:
            r=self.api.request('community/performance/search',
                {'kind':'SQL','from':self.from_ms,'to':int(time.time()*1000)+1,
                 'keyword':self.report_id,'page':1,'size':100},self.admin)
            if r.ok and isinstance(r.data,dict) and r.data.get('available'):
                rows=[x for x in r.data.get('records',[])
                      if isinstance(x,dict) and str(x.get('reportId'))==self.report_id]
                pool_ms=[x['poolMs'] for x in rows if isinstance(x.get('poolMs'),(int,float))
                         and math.isfinite(x['poolMs']) and x['poolMs']>=0]
                result['jdbc_sql_sample_count']=len(rows)
                result['jdbc_pool_timing_sample_count']=len(pool_ms)
                result['jdbc_pool_p95_ms']=percentile(pool_ms,.95)
                result['jdbc_pool_max_ms']=max(pool_ms) if pool_ms else None
                result['jdbc_sql_sample_failures']=sum(x.get('success') is False for x in rows)
            else:
                result['jdbc_sql_sample_unavailable']=True
        except (ValueError,TypeError,KeyError,OSError):
            result['jdbc_sql_sample_unavailable']=True
        print('MONITOR SUMMARY '+json.dumps(result,sort_keys=True),flush=True)
        complete=(not self.errors and len(gc)>=2 and len(proc)>=2 and len(pools)>=2
                  and len(batch)>=2 and any(s['phase']=='during' for s in self.samples))
        return complete
