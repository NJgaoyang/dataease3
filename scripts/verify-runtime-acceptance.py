#!/usr/bin/env python3
"""Operator-run local DataEase acceptance checks. No credentials stored or logged."""
import argparse, base64, collections, copy, getpass, hashlib, json, time, urllib.request, urllib.error, uuid
p=argparse.ArgumentParser(description=__doc__)
p.add_argument('--write-tests',action='store_true',help='Create, publish and clean up isolated test reports')
p.add_argument('--public-only',action='store_true',help='Run unauthenticated service checks only')
p.add_argument('--max-reports',type=int,default=6,help='Maximum published reports to sample')
args=p.parse_args()
BASE='http://127.0.0.1:8100/de2api/'
token=None
results=[]
created=[]
incomplete=[]
def call(path, body=None, *, name=None, auth=True, expected=200, method=None):
    h={'Content-Type':'application/json','Accept-Language':'zh-CN'}
    if auth and token: h['X-DE-TOKEN']=token
    t=time.monotonic()
    q=urllib.request.Request(BASE+path,data=None if body is None else json.dumps(body,ensure_ascii=False).encode(),headers=h,method=method)
    status=0; obj={}
    try:
        with urllib.request.urlopen(q,timeout=60) as r:
            status=r.status;obj=json.load(r)
    except urllib.error.HTTPError as e:
        status=e.code
        try:obj=json.load(e)
        except Exception:pass
    except (OSError,ValueError):pass
    if not isinstance(obj,dict):obj={}
    code=obj.get('code')
    ok=status==expected and (code==0 if expected==200 else code!=0)
    results.append(ok)
    print(('PASS' if ok else 'FAIL'),name or path,'HTTP',status,'code',code,'ms',round((time.monotonic()-t)*1000),flush=True)
    return ok,obj.get('data')
def nodes(o):
    if isinstance(o,list):
        for x in o:yield from nodes(x)
    elif isinstance(o,dict):
        if 'id' in o:yield o
        for k in ('children','records','list'):yield from nodes(o.get(k))
def chart_query(chart,label):
    c=copy.deepcopy(chart)
    c.pop('data',None)
    if c.get('type')=='VQuery':return True,None
    for key in ('xAxis','xAxisExt','yAxis','yAxisExt','extBubble','extLabel','extStack','extTooltip','extColor'):
        for field in c.get(key) or []:
            if isinstance(field,dict) and isinstance(field.get('originName'),str):
                field['originName']=base64.b64encode(field['originName'].encode()).decode()
    return call('chartData/getData',c,name=label)
def read_canvas(ident,kind,table='core'):
    return call('dataVisualization/findById',{'id':ident,'busiFlag':kind,'resourceTable':table,'source':'main'},name='load '+kind+' '+table+' '+str(ident))
def assertion(label,ok):
    results.append(bool(ok))
    print('PASS' if ok else 'FAIL',label,flush=True)
    return bool(ok)
def active_chart_ids(canvas):
    """Mirror VisualizationUtils.activeChartIds, including nested groups/tabs/screens."""
    raw=canvas.get('componentData')
    components=json.loads(raw) if isinstance(raw,str) else raw
    if not isinstance(components,list):
        raise ValueError('Canvas componentData must be an array')
    ids=set()
    def walk(items):
        for item in items or []:
            if not isinstance(item,dict):continue
            kind=item.get('component')
            if kind=='UserView' and item.get('innerType')!='VQuery':
                if item.get('id') is not None:ids.add(str(item['id']))
            elif kind=='Group':
                walk(item.get('propValue'))
            elif kind in ('DeTabs','DeScreen'):
                for tab in item.get('propValue') or []:
                    if isinstance(tab,dict):walk(tab.get('componentData'))
    walk(components)
    return ids
def template_samples(canvas,label):
    active=active_chart_ids(canvas)
    views=[c for c in (canvas.get('canvasViewInfo') or {}).values()
           if isinstance(c,dict) and str(c.get('id')) in active and c.get('dataFrom')=='template' and c.get('type')!='VQuery']
    available={str(c.get('id')) for c in (canvas.get('canvasViewInfo') or {}).values() if isinstance(c,dict)}
    if not assertion(label+' active chart references present',active <= available):return None
    if not views:
        print('SKIP',label,'no template sample charts')
        return None
    samples=collections.Counter()
    good=True
    populated=0
    empty=0
    for c in views:
        ok,d=chart_query(c,label+' chart '+str(c.get('id')))
        if ok:
            ok=assertion(label+' chart identity '+str(c.get('id')),
                         isinstance(d,dict) and str(d.get('id'))==str(c.get('id'))
                         and str(d.get('sceneId'))==str(c.get('sceneId'))
                         and d.get('dataFrom')=='template')
        if ok:
            # A template can legitimately contain a component with no sample rows.
            # Preserve null in the baseline instead of treating it as a failure.
            # Any populated -> null (or null -> populated) change remains detectable.
            data=d.get('data')
            if data is None:empty+=1
            else:populated+=1
            digest=hashlib.sha256(json.dumps([c.get('type'),c.get('title'),data],
                  sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()
            samples[digest]+=1
        else:good=False
    print('  ',label,'populated',populated,'null baseline',empty,flush=True)
    if not populated:
        print('SKIP',label,'all samples null; cannot establish a meaningful populated-data baseline')
        return None
    return samples if good else None
def save_body(canvas,kind,name,revision,**extra):
    body={k:canvas.get(k) for k in ('canvasStyleData','componentData','canvasViewInfo','materialBundle','materialSourceTemplateId')}
    body.update(name=name,pid=0,type=kind,nodeType='leaf',mobileLayout=bool(canvas.get('mobileLayout')),
                contentId=revision,checkHistory=True,expectedContentId=canvas.get('contentId') or '0')
    body.update(extra)
    return body
def publish(ident,kind,draft,name):
    return call('dataVisualization/updatePublishStatus',{'id':ident,'type':kind,'name':name,'status':1,
         'mobileLayout':bool(draft.get('mobileLayout')),'checkHistory':True,'expectedContentId':draft.get('contentId'),
         'activeViewIds':list((draft.get('canvasViewInfo') or {}).keys())},name='publish '+kind+' '+str(ident))[0]
def copy_template(kind,source,samples):
    start=len(results)
    name='__DE_ACCEPTANCE_COPY_'+uuid.uuid4().hex[:12]
    ok,ident=call('dataVisualization/copy',{'id':source['id'],'type':kind,'nodeType':'leaf','name':name,'pid':0},name='template copy '+kind)
    if not ok or not isinstance(ident,(str,int)):return
    created.append((str(ident),kind))
    print('CREATED TEST COPY',ident,name,flush=True)
    ok,draft=call('dataVisualization/findCopyResource/'+str(ident)+'/'+kind,name='open copied editor '+kind)
    if not ok or not isinstance(draft,dict):return
    original_ids=set((source.get('canvasViewInfo') or {}).keys())
    new_ids=set((draft.get('canvasViewInfo') or {}).keys())
    assertion('copy chart IDs are independent',bool(new_ids) and not (original_ids & new_ids))
    got=template_samples(draft,'copied draft')
    assertion('copied draft sample data equals source',got is not None and got==samples)
    rev=uuid.uuid4().hex
    body=save_body(draft,kind,name,rev,id=ident,optType='copy')
    ok,saved=call('dataVisualization/saveCanvas',body,name='finalize copied template '+kind)
    if not ok:return
    assertion('copy save retains allocated ID',str(saved)==str(ident))
    ok,draft=read_canvas(ident,kind,'snapshot')
    if not ok or not isinstance(draft,dict):return
    if publish(ident,kind,draft,name):
        ok,published=read_canvas(ident,kind)
        if ok and isinstance(published,dict):
            got=template_samples(published,'copied published')
            assertion('copied published sample data equals source',got is not None and got==samples)
            ok,reopened=read_canvas(ident,kind)
            if ok and isinstance(reopened,dict):
                got=template_samples(reopened,'copied reopened')
                assertion('reopened copy sample data equals source',got is not None and got==samples)
            ok,original=read_canvas(source['id'],kind)
            if ok and isinstance(original,dict):
                got=template_samples(original,'original after copy')
                assertion('source report unchanged after copy',got is not None and got==samples)
                return all(results[start:])
    return False
def write_template(kind,template):
    start=len(results)
    params={'type':kind}
    if template.get('source')=='market':
        params.update(newFrom='new_market_template',resourceName=template['id'],templateUrl=(template.get('metas') or {}).get('theme_repo'))
    else:
        params.update(newFrom='new_inner_template',templateId=template['id'])
    ok,v=call('dataVisualization/decompression',params,name='template preview '+kind)
    if not ok or not isinstance(v,dict):return
    samples=template_samples(v,'template preview')
    if v.get('appData'):
        print('SKIP template write: application import requires separate data source mapping');return False
    if not args.write_tests:return False
    if samples is None:
        print('SKIP copy: template source is not healthy');return False
    rev=uuid.uuid4().hex
    name='__DE_ACCEPTANCE_'+rev[:12]
    body=save_body(v,kind,name,rev,id=v.get('id'))
    ok,new_id=call('dataVisualization/saveCanvas',body,name='template first save '+kind)
    if not ok or not isinstance(new_id,(str,int)):return False
    created.append((str(new_id),kind))
    print('CREATED TEST REPORT',new_id,name,flush=True)
    assertion('first save retains preview ID',str(new_id)==str(v.get('id')))
    ok,draft=read_canvas(new_id,kind,'snapshot')
    if not ok or not isinstance(draft,dict):return False
    got=template_samples(draft,'saved draft')
    assertion('saved sample data equals preview',got is not None and got==samples)
    if publish(new_id,kind,draft,name):
        ok,published=read_canvas(new_id,kind)
        if ok and isinstance(published,dict):
            got=template_samples(published,'published template')
            if assertion('published sample data equals preview',got is not None and got==samples):
                if not copy_template(kind,published,got):
                    incomplete.append(kind+' copy lifecycle')
                return all(results[start:])
    return False
for path in ('model','community/capabilities','sysParameter/defaultLogin','sysParameter/requestTimeOut'):
    call(path,auth=False)
call('user/info',auth=False,expected=401)
if args.public_only:
    print('SUMMARY',sum(results),'/',len(results));raise SystemExit(0 if all(results) else 1)
account=input('Test account [admin]: ').strip() or 'admin'
password=getpass.getpass('Test password (not displayed): ')
ok,login=call('login/localLogin',{'name':account,'pwd':password,'origin':0},auth=False)
del password
if not ok or not isinstance(login,dict) or not login.get('token') or login.get('mfa') or login.get('invalidPwd'):
    print('BLOCKED: login failed, MFA or password change required');raise SystemExit(2)
token=login['token'];del login
try:
    for path in ('user/info','enterprise/session/organizations','role/query','enterprise/session/page/1/20'):
        call(path)
    for path,kind in [('datasource/tree','datasource'),('datasetTree/tree','dataset')]:
        ok,v=call(path,{'busiFlag':kind,'weight':1})
        if ok: print('  resource tree nodes',len(list(nodes(v))))
    remaining=max(0,min(args.max_reports,20))
    templates=[]
    for path in ('templateMarket/search?localOnly=true','templateMarket/search'):
        ok,market=call(path)
        if ok and isinstance(market,dict):
            for item in market.get('contents') or []:
                if isinstance(item,dict) and item.get('id') and item.get('classify')!='app':
                    templates.append(item)
        print('  available style templates',len(templates))
    for kind in ('dashboard','dataV'):
        ok,v=call('dataVisualization/tree',{'busiFlag':kind,'weight':1,'resourceTable':'core'})
        leaves=[n for n in nodes(v) if n.get('leaf') is True]
        print('  ',kind,'visible reports',len(leaves))
        healthy_source=None
        for n in leaves[:min(3,remaining)]:
            remaining-=1
            ok,canvas=read_canvas(n['id'],kind)
            if ok and isinstance(canvas,dict) and canvas.get('status') in (1,2):
                views=list((canvas.get('canvasViewInfo') or {}).values())
                if any(isinstance(c,dict) and c.get('dataFrom')=='template' for c in views):
                    got=template_samples(canvas,'existing template')
                    if got is not None and healthy_source is None:healthy_source=(canvas,got)
                else:
                    for c in views[:3]:
                        if isinstance(c,dict):chart_query(c,'existing chart '+str(c.get('id')))
        candidates=[n for n in templates if n.get('templateType')==('PANEL' if kind=='dashboard' else 'SCREEN')]
        tested=False
        if candidates:tested=write_template(kind,candidates[0])
        else:
            if args.write_tests:incomplete.append(kind+' new template')
            print('SKIP: no style template returned for',kind)
        if args.write_tests and not tested:
            incomplete.append(kind+' new template lifecycle')
            if healthy_source:
                if not copy_template(kind,*healthy_source):incomplete.append(kind+' copy lifecycle')
            else:
                incomplete.append(kind+' copy source')
                print('SKIP: no verified healthy template copy source for',kind)
finally:
    for ident,kind in reversed(created):
        ok,_=call('dataVisualization/deleteLogic',{'id':ident,'busiFlag':kind},name='cleanup isolated report '+ident)
        if not ok:print('RETAINED TEST REPORT',ident)
    ok,_=call('logout',name='logout')
    if ok:call('user/info',name='revoked session after logout',expected=401)
    token=None
print('SUMMARY',sum(results),'passed of',len(results),'checks; failures',len(results)-sum(results))
print('INCOMPLETE requested scenarios:', ', '.join(incomplete) or 'none recorded')
print('NOT COVERED: multi-role cross-organization, row/column result comparison, browser rendering, export files and long-running load.')
raise SystemExit(1 if not all(results) else 2 if incomplete else 0)
