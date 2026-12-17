#!/usr/bin/env python3
"""Live RBAC acceptance on a test installation. Creates and cleans only its own fixtures."""
import argparse
import collections
import os
import tempfile
from pathlib import Path
import base64
import copy
import getpass
import json
import secrets
import sys
import time
import urllib.error
import urllib.request

DENIED_CODES = {70001, 70002}
PERMISSIONS = ('READ', 'USER', 'EXPORT', 'EXPORT_VIEW', 'EXPORT_DETAIL', 'MANAGE', 'AUTH')
PREFIX = '__DE_RBAC_' + secrets.token_hex(5)
BASE = 'http://127.0.0.1:8100/de2api/'
results = []
incomplete = []
cleanup = []
actors = []
actor_credentials = {}
report_checks = []
report_skips = []
report_coverage = {}
report_started = int(time.time())
report_path = Path(__file__).resolve().parent.parent / 'tests/browser/output/permission-live-last.json'


def persist_report(exit_code):
    """Only persist test assertions and fixed diagnostics, not HTTP bodies or credentials."""
    report_path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        'run': PREFIX, 'started_at': report_started, 'finished_at': int(time.time()),
        'passed': sum(results), 'failed': len(results)-sum(results),
        'total': len(results), 'incomplete': list(incomplete),
        'coverage': report_coverage,
        'extended_summary': dict(collections.Counter(report_coverage.values())),
        'checks': report_checks, 'skips': report_skips,
        'exit_code': exit_code
    }
    tmp = None
    try:
        with tempfile.NamedTemporaryFile(mode='w', encoding='utf-8', dir=str(report_path.parent),
                                         prefix='.permission-live-', delete=False) as f:
            tmp = f.name
            json.dump(payload, f, ensure_ascii=False, indent=2)
            f.write('\n')
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, str(report_path))
        tmp = None
        print('REPORT', report_path, flush=True)
    finally:
        if tmp is not None:
            os.unlink(tmp)


class Blocked(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """Never forward the test session or share header to a redirected URL."""
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Response:
    def __init__(self,status,code,data,elapsed,empty_body=False,headers=None,raw=b"",success=None):
        self.status=status
        self.code=code
        self.success=success
        self.data=data
        self.elapsed=elapsed
        self.empty_body=empty_body
        self.headers=headers or {}
        self.raw=raw

    @property
    def ok(self):
        return self.status == 200 and self.code == 0


def request(path, body=None, token=None, method=None, headers=None, binary=False):
    headers = dict({'Content-Type':'application/json','Accept-Language':'zh-CN'}, **(headers or {}))
    if token:
        headers['X-DE-TOKEN'] = token
    req = urllib.request.Request(BASE + path, data=None if body is None else json.dumps(body).encode(),
                                 headers=headers, method=method)
    start = time.monotonic()
    raw=b''
    response_headers={}
    try:
        with urllib.request.build_opener(NoRedirect()).open(req, timeout=45) as r:
            status, raw = r.status, r.read()
            response_headers=r.headers
    except urllib.error.HTTPError as e:
        status, raw = e.code, e.read()
        response_headers=e.headers
    except OSError:
        status=0
    try:
        obj=json.loads(raw)
    except (ValueError,UnicodeError):
        obj={}
    if not isinstance(obj, dict):
        obj = {}
    return Response(status, obj.get('code'), obj.get('data'), round((time.monotonic()-start)*1000),
                    not raw.strip(), response_headers, raw if binary else b'', success=obj.get('success'))


def record(label, passed, detail=''):
    results.append(bool(passed))
    report_checks.append({'label': str(label), 'passed': bool(passed), 'detail': str(detail)})
    print('PASS' if passed else 'FAIL', label, detail, flush=True)
    return bool(passed)


def skip(label, reason):
    incomplete.append(label)
    report_skips.append({'label': str(label), 'reason': str(reason)})
    print('SKIP', label, reason, flush=True)


def check(label, path, body=None, token=None, expect='allow', method=None):
    r = request(path, body, token, method)
    if expect == 'allow':
        ok = r.ok
    elif expect == 'deny':
        # Do not count 404 route-not-found, 409, validation errors, or server errors as successful authorization.
        ok = r.status == 403 and r.code in DENIED_CODES
    elif expect == 'menu-deny':
        # Only explicit menu-boundary probes may credit the interceptor's empty 403.
        ok = r.status == 403 and (r.empty_body or r.code in DENIED_CODES)
    elif expect == 'unauth':
        ok = r.status == 401 and r.code == 20001
    else:
        raise ValueError(expect)
    record(label, ok, 'expected='+expect+' HTTP='+str(r.status)+' code='+str(r.code)+' ms='+str(r.elapsed)+(' empty-body' if r.empty_body else ''))
    return r


def required(label, path, body=None, token=None, method=None):
    r = check(label, path, body, token, method=method)
    if not r.ok:
        raise Blocked(label)
    return r.data


def as_id(value):
    if isinstance(value, dict):
        value = value.get('id')
    if isinstance(value, bool) or not isinstance(value, (str, int)) or not str(value).isdigit() or int(value) <= 0:
        raise Blocked('Missing valid fixture ID')
    return str(value)


def ids(obj):
    if isinstance(obj, list):
        for item in obj:
            yield from ids(item)
    elif isinstance(obj, dict):
        if obj.get('id') is not None:
            yield str(obj['id'])
        for key in ('children', 'records', 'nodes', 'list'):
            yield from ids(obj.get(key))


def leaves(obj):
    if isinstance(obj, list):
        for item in obj:
            yield from leaves(item)
    elif isinstance(obj, dict):
        if obj.get('leaf') is True and obj.get('id') is not None:
            yield str(obj['id'])
        for key in ('children', 'nodes'):
            yield from leaves(obj.get(key))


def login(account, password, label, temp=False):
    data = required(label+' login', 'login/localLogin', {'name': account, 'pwd': password, 'origin': 0})
    if not isinstance(data, dict) or not data.get('token') or data.get('mfa'):
        raise Blocked(label+' MFA or missing session')
    token = data['token']
    if bool((data.get('invalidPwd') or {}).get('invalid')) != temp:
        raise Blocked(label+' unexpected password rotation requirement')
    return token


def org_switch(token, org):
    d = required('switch organization '+org, 'enterprise/session/switch-org/'+org, {}, token)
    if not isinstance(d, dict) or not d.get('token'):
        raise Blocked('No switched token')
    return d['token']


def identity(token, label, org, system=False, org_admin=False):
    d = required(label+' identity', 'user/info', token=token)
    if not isinstance(d, dict) or not record(label+' identity flags',
            str(d.get('oid')) == str(org) and bool(d.get('systemAdmin')) == system
            and (system or bool(d.get('orgAdmin')) == org_admin)):
        raise Blocked(label+' wrong identity')
    return d


def create_user(admin, org, rid, label, account=None):
    account = account or PREFIX.lower()+'_'+label
    d = required('create '+label, 'user/create',
                 {'account': account, 'name': account, 'defaultOid':org, 'roleIds':[rid], 'enable':True}, admin)
    if not isinstance(d,dict):raise Blocked('Missing user response')
    uid=as_id(d.get('userId'))
    cleanup.append(('user',uid,org,None))
    print('FIXTURE user',uid,org,flush=True)
    if not d.get('password'):raise Blocked('Missing temporary credential for '+label)
    temp = login(account, d['password'], label+' temporary', temp=True)
    policy = request('community/password-policy').data or {}
    minimum = int(policy.get('minLength',10))
    maximum = int(policy.get('maxLength',72))
    length = min(maximum, max(minimum, 32))
    permanent = ('Aa1!'+secrets.token_hex(36))[:length]
    required(label+' rotate temporary password','login/modifyInvalidPwd',
             {'uid':uid,'pwd':d['password'],'newPwd':permanent},temp)
    check(label+' temporary session revoked','user/info',token=temp,expect='unauth')
    token=login(account,permanent,label)
    actors.append((label,token))
    actor_credentials[label]=(account,permanent)
    return uid,token


def grant(admin, org, role, kind, ident, weight, ext=0, actor=None, expect='allow'):
    return check('grant '+kind+' '+str(weight)+'/'+str(ext), 'auth/saveSubjectPermission',
                 {'id':role,'type':1,'flag':kind,'oid':org,
                  'permissions':[{'id':ident,'weight':weight,'ext':ext}]},
                 actor or admin, expect=expect)


def menu_grant(admin, org, role, ident, weight):
    if not grant(admin,org,role,'MENU',ident,weight).ok:
        raise Blocked('Failed to set menu prerequisite '+str(ident))


def matrix(token, label, kind, ident, allowed):
    for action in PERMISSIONS:
        check(label+' '+kind+' '+action, 'auth/checkAuth',
              {'id':ident,'busiEnum':kind,'authEnum':action},token,
              expect='allow' if action in allowed else 'deny')


def tree(token, kind):
    if kind in ('PANEL','SCREEN'):
        return request('dataVisualization/tree',{'busiFlag':'dashboard' if kind=='PANEL' else 'dataV',
                       'weight':1,'resourceTable':'core'},token)
    return request(('datasetTree' if kind=='DATASET' else 'datasource')+'/tree',
                   {'busiFlag':'dataset' if kind=='DATASET' else 'datasource','weight':1},token)


def visible(token, label, kind, ident, wanted):
    r=tree(token,kind)
    record(label+' '+kind+' list visibility',r.ok and ((ident in set(ids(r.data)))==wanted),
           'HTTP='+str(r.status)+' code='+str(r.code))


def canvas_read(token,label,kind,ident,allow,table='core'):
    return check(label+' '+kind+' '+table+' read','dataVisualization/findById',
                 {'id':ident,'busiFlag':'dashboard' if kind=='PANEL' else 'dataV',
                  'resourceTable':table,'source':'main'},token,expect='allow' if allow else 'deny')


def create_canvas(admin,org,kind,suffix):
    typ='dashboard' if kind=='PANEL' else 'dataV'
    name=PREFIX+'_'+suffix
    revision=secrets.token_hex(16)
    body={'name':name,'pid':0,'type':typ,'nodeType':'leaf','componentData':'[]',
          'canvasStyleData':'{}','canvasViewInfo':{},'contentId':revision,
          'checkHistory':True,'expectedContentId':None,'mobileLayout':False}
    ident=as_id(required('create '+suffix,'dataVisualization/saveCanvas',body,admin))
    cleanup.append((kind,ident,org,typ))
    print('FIXTURE',kind,ident,org,flush=True)
    required('publish '+suffix,'dataVisualization/updatePublishStatus',
             {'id':ident,'type':typ,'name':name,'status':1,'mobileLayout':False,
              'checkHistory':True,'expectedContentId':revision,'activeViewIds':[]},admin)
    return ident


def create_folder(admin,org,kind):
    path='datasetTree/create' if kind=='DATASET' else 'datasource/createFolder'
    body={'name':PREFIX+'_'+kind,'pid':0,'nodeType':'folder'}
    ident=as_id(required('create isolated '+kind+' folder',path,body,admin))
    cleanup.append((kind,ident,org,None))
    print('FIXTURE',kind,ident,org,flush=True)
    return ident


def test_canvas_actions(token, label, kind, ident, allow_manage, org):
    typ='dashboard' if kind=='PANEL' else 'dataV'
    want='allow' if allow_manage else 'deny'
    check(label+' edit metadata','dataVisualization/updateBase',
          {'id':ident,'type':typ,'name':PREFIX+'_edit_'+kind},token,expect=want)
    check(label+' share management','share/status/'+ident,token=token,expect=want)
    # Copy also requires destination creation; negative checks never touch existing reports.
    if not allow_manage:
        r=check(label+' copy denied','dataVisualization/copy',
                {'id':ident,'type':typ,'nodeType':'leaf','name':PREFIX+'_unexpected_copy','pid':0},
                token,expect='deny')
        if r.ok:
            cleanup.append((kind,as_id(r.data),org,typ))


def fixture_number():
    # Client-generated table/field IDs, as in the editor. Never reuse existing IDs.
    return str((1 << 60) + secrets.randbelow(1 << 59))


def constant_dataset(admin, org, folder, source_id, extended=False):
    candidates=[source_id] if source_id else list(leaves(tree(admin,'DATASOURCE').data))
    chosen=None
    for ident in candidates:
        r=request('datasource/get/'+str(ident),token=admin)
        if r.ok and isinstance(r.data,dict) and str(r.data.get('type','')).lower()=='starrocks':
            chosen=str(ident)
            break
    if not chosen:
        skip('row/column actual data','no usable StarRocks datasource found; use --starrocks-id ID')
        return None
    # Exactly two known rows, no physical table access, no DDL/DML.
    sql="SELECT 'A' AS rbac_region, 'alpha' AS rbac_secret UNION ALL SELECT 'B', 'beta'"
    if extended:
        sql="SELECT 'A' AS rbac_region, 'alpha' AS rbac_secret, 'G' AS rbac_group UNION ALL SELECT 'B', 'beta', 'G'"
    name=PREFIX+'_sql'
    table={'id':fixture_number(),'name':name,'tableName':name,'type':'sql','datasourceId':chosen,
           'info':json.dumps({'table':name,'sql':base64.b64encode(sql.encode()).decode()}),
           'isCross':False}
    fields=required('constant SQL field discovery','datasetData/tableField',table,admin)
    if not isinstance(fields,list) or len(fields)!=(3 if extended else 2):
        skip('row/column actual data','constant SQL did not return expected fields')
        return None
    for f in fields:
        f.update(id=fixture_number(),datasetTableId=table['id'],datasourceId=chosen,checked=True)
    region=next((f for f in fields if str(f.get('originName','')).lower()=='rbac_region'),None)
    secret=next((f for f in fields if str(f.get('originName','')).lower()=='rbac_secret'),None)
    if not region or not secret:
        skip('row/column actual data','unexpected constant SQL field names')
        return None
    union=[{'currentDs':table,'currentDsField':[f['id'] for f in fields],
            'currentDsFields':copy.deepcopy(fields),'childrenDs':[],'allChildCount':0}]
    body={'name':name,'pid':folder,'nodeType':'dataset','type':'union','mode':0,'isCross':False,
          'union':union,'allFields':fields}
    result=required('create isolated SQL dataset','datasetTree/create',body,admin)
    ident=as_id(result)
    cleanup.append(('DATASET',ident,org,None))
    return ident,region['id'],secret['id'],chosen


def enum_values(token,label,field,expected):
    r=check(label,'datasetData/enumValue',{'fieldIds':[field],'resultMode':0},token)
    if r.ok:
        return record(label+' exact values',isinstance(r.data,list) and sorted(map(str,r.data))==sorted(expected))
    return False


def apply_policy(admin,dataset,target_type,target_id,region,secret):
    common={'datasetId':dataset,'authTargetType':target_type,'authTargetId':target_id,'enable':True}
    row=dict(common,exportData=True,tree={'logic':'and','items':[
        {'type':'item','fieldId':region,'filterType':'enum','enumValue':['A']}]})
    required('save isolated row policy '+target_type,'dataset/rowPermissions/save',row,admin)
    col=dict(common,permissions=json.dumps({'enable':True,'columns':[
        {'id':secret,'selected':True,'opt':'Prohibit','name':'rbac_secret','deType':0}]}))
    required('save isolated column policy '+target_type,'dataset/columnPermissions/save',col,admin)


def data_policy_test(admin,custom,org,role,folder,source,admin_uid,org_admin=None,extended=None):
    fixture=constant_dataset(admin,org,folder,source,extended is not None)
    if fixture is None:return
    dataset,region,secret,source_id=fixture
    # Grant only this run's disposable role on this run's dataset.
    if not grant(admin,org,role,'DATASET',dataset,9,111).ok:
        raise Blocked('SQL dataset grant')
    # The raw configuration endpoint needs menu MANAGE as well as object MANAGE.
    # Grant the former solely to this run's disposable role, prove the route
    # gate is open, then check the latter. Never grant the existing source.
    menu_grant(admin,org,role,6,7)
    check('datasource manage menu prerequisite','auth/checkAuth',
          {'id':6,'busiEnum':'MENU','authEnum':'MANAGE'},custom)
    check('raw datasource configuration denied despite dataset grant','datasource/get/'+source_id,token=custom,expect='deny')
    menu_grant(admin,org,role,6,1)
    # Positive dataset API control before testing same-session revocation.
    r=check('granted dataset metadata read','datasetTree/get/'+dataset,{},custom)
    if r.ok:
        record('granted dataset metadata identity',isinstance(r.data,dict) and str(r.data.get('id'))==dataset)
    enum_values(admin,'administrator baseline region',region,['A','B'])
    enum_values(admin,'administrator baseline secret',secret,['alpha','beta'])
    enum_values(custom,'custom baseline region',region,['A','B'])
    enum_values(custom,'custom baseline secret',secret,['alpha','beta'])
    apply_policy(admin,dataset,'role',role,region,secret)
    enum_values(custom,'custom restricted region same session',region,['A'])
    check('custom hidden column rejected','datasetData/enumValue',{'fieldIds':[secret],'resultMode':0},custom,expect='deny')
    # Administrator exemption must be proven even when a rule directly targets them.
    apply_policy(admin,dataset,'user',admin_uid,region,secret)
    enum_values(admin,'system admin targeted row exemption',region,['A','B'])
    enum_values(admin,'system admin targeted column exemption',secret,['alpha','beta'])
    if org_admin:
        uid,t=org_admin
        apply_policy(admin,dataset,'user',uid,region,secret)
        enum_values(t,'org admin targeted row exemption',region,['A','B'])
        enum_values(t,'org admin targeted column exemption',secret,['alpha','beta'])
    else:
        skip('org admin row/column exemption','no removable org admin fixture')
    if extended is not None:extended(dataset,region,secret)
    if not grant(admin,org,role,'DATASET',dataset,0).ok:raise Blocked('SQL dataset revoke')
    # No explicit data-source grant exists: a saved dataset grant must not grant raw source access.
    check('dataset access revoked on same session','datasetTree/get/'+dataset,{},custom,expect='deny')
    check('revoked dataset permission','auth/checkAuth',
          {'id':dataset,'busiEnum':'DATASET','authEnum':'READ'},custom,expect='deny')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--write-tests',action='store_true',help='Opt in to temporary role/user/resource creation')
    parser.add_argument('--public-only',action='store_true',help='No login or resource changes')
    parser.add_argument('--starrocks-id',help='Use a specific existing StarRocks connection for the constant-SQL fixture')
    parser.add_argument('--extended',action='store_true',help='Run additional permission-chain tests using disposable chart fixtures')
    parser.add_argument('--sso',action='store_true',help='Opt in to real mobile SSO; prompt for secret')
    parser.add_argument('--browser',action='store_true',help='Opt in to browser checks (Playwright Chromium required)')
    parser.add_argument('--workers',type=int,default=4,help='Concurrent chart requests, 2..16')
    parser.add_argument('--soak-seconds',type=int,default=0,help='Optional sustained test duration, 0..86400 seconds')
    parser.add_argument('--monitor-pid',type=int,default=0,
                        help='Read-only JVM and metadata pool sampling during a soak of at most 300 seconds')
    parser.add_argument('--dashboard-load',action='store_true',
                        help='Create temporary 8/16/32-table dashboards and measure five real browser loads each')
    args=parser.parse_args()
    if args.dashboard_load and not args.write_tests:parser.error('--dashboard-load requires --write-tests')
    if args.monitor_pid and (args.monitor_pid<1 or not 15<=args.soak_seconds<=300):
        parser.error('--monitor-pid requires a valid local Java PID and a 15..300 second soak')
    if not 2<=args.workers<=16 or not 0<=args.soak_seconds<=86400:parser.error('invalid workload limits')
    if (args.sso or args.browser or args.soak_seconds or args.dashboard_load) and not args.extended:parser.error('requires --extended')
    print('RUN',PREFIX,flush=True)
    for p in ('user/info','role/query','auth/checkAuth','dataVisualization/findById',
              'dataset/rowPermissions/pager/1/1/10','dataset/columnPermissions/pager/1/1/10'):
        body={'id':'1','busiEnum':'PANEL','authEnum':'READ'} if p=='auth/checkAuth' else (
             {'id':'1','busiFlag':'dashboard','resourceTable':'core'} if p=='dataVisualization/findById' else None)
        check('anonymous '+p,p,body,expect='unauth')
        check('invalid token '+p,p,body,token='invalid-test-token',expect='unauth')
    if args.public_only:
        print('SUMMARY',sum(results),'passed of',len(results),'failed',len(results)-sum(results))
        return 0 if all(results) else 1
    if not args.write_tests:
        print('Use --write-tests on a test server for the full fixture-based matrix.')
        return 2
    account=input('System administrator [admin]: ').strip() or 'admin'
    password=getpass.getpass('Administrator password: ')
    admin=None
    extended_started=False
    oa_fixture=None
    org=None
    active=None
    try:
        admin=login(account,password,'administrator')
        del password
        info=required('administrator identity','user/info',token=admin)
        if not isinstance(info,dict) or info.get('systemAdmin') is not True:
            raise Blocked('System administrator required')
        org=as_id(info.get('oid'));active=org
        roles=required('local role catalog','role/query',token=admin)
        orgroles=[r for r in roles if r.get('typeCode')==9]
        # Snapshot existing data-set IDs for read-only negative policy/metadata checks.
        existing=tree(admin,'DATASET')
        dataset_id=next(iter(leaves(existing.data)),None) if existing.ok else None
        role=as_id(required('create custom role','role/create',
                            {'name':PREFIX+'_custom','typeCode':0,'desc':'isolated acceptance'},admin))
        cleanup.append(('role',role,org,None))
        uid,custom=create_user(admin,org,role,'custom')
        identity(custom,'custom',org)
        # Check the route/menu gate itself before granting menu entry.
        for kind,path,mid in [('DATASET','datasetTree/tree',5),('DATASOURCE','datasource/tree',6)]:
            check('no menu '+kind+' gate',path,
                  {'busiFlag':kind.lower(),'weight':1},custom,expect='menu-deny')
        # Object-level tests below must pass the menu gate. Do not grant any
        # actual dataset/source object by granting its menu.
        menu_grant(admin,org,role,5,1)
        menu_grant(admin,org,role,6,1)
        for mid in (5,6):
            check('menu read prerequisite '+str(mid),'auth/checkAuth',
                  {'id':mid,'busiEnum':'MENU','authEnum':'READ'},custom)
        for kind in ('DATASET','DATASOURCE'):
            r=tree(custom,kind)
            if not record('menu entry '+kind,r.ok,'HTTP='+str(r.status)+' code='+str(r.code)):
                raise Blocked('Menu prerequisite failed for '+kind)
        outsider_org=as_id(required('create foreign test organization','org/page/create',
                            {'name':PREFIX+'_foreign','pid':org,'adminIds':[]},admin))
        cleanup.append(('org',outsider_org,outsider_org,None))
        admin=org_switch(admin,outsider_org);active=outsider_org
        foreign=create_canvas(admin,outsider_org,'PANEL','foreign_panel')
        admin=org_switch(admin,org);active=org
        resources={k:create_canvas(admin,org,k,k.lower()) for k in ('PANEL','SCREEN')}
        resources.update({k:create_folder(admin,org,k) for k in ('DATASET','DATASOURCE')})
        for k,rid in resources.items():
            matrix(admin,'system admin no grant',k,rid,set(PERMISSIONS))
            matrix(custom,'custom no grant',k,rid,set())
            visible(custom,'custom no grant',k,rid,False)
        matrix(admin,'system admin foreign', 'PANEL',foreign,set(PERMISSIONS))
        canvas_read(admin,'system admin foreign','PANEL',foreign,True)
        matrix(custom,'custom foreign','PANEL',foreign,set())
        canvas_read(custom,'custom foreign','PANEL',foreign,False)
        check('foreign organization switch forbidden','enterprise/session/switch-org/'+outsider_org,{},custom,expect='deny')
        r=check('custom cannot create roles','role/create',
              {'name':PREFIX+'_unexpected_role','typeCode':0},custom,expect='menu-deny')
        if r.ok:cleanup.append(('role',as_id(r.data),org,None))
        # Direct endpoint checks: avoid interpreting a blocked UI/menu as sufficient protection.
        for k in ('PANEL','SCREEN'):
            canvas_read(custom,'no grant',k,resources[k],False)
            canvas_read(custom,'no grant',k,resources[k],False,'snapshot')
        if dataset_id:
            check('admin existing dataset read control','datasetTree/get/'+dataset_id,{},admin)
            check('ungranted dataset read denied','datasetTree/get/'+dataset_id,{},custom,expect='deny')
            check('ungranted dataset raw details denied','datasetTree/details/'+dataset_id,{},custom,expect='deny')
            for policy in ('rowPermissions','columnPermissions'):
                check('ungranted '+policy+' metadata denied','dataset/'+policy+'/pager/'+dataset_id+'/1/10',
                      token=custom,expect='deny')
        else:
            skip('existing dataset direct endpoint checks','no existing dataset leaf')
        # Positive/negative matrix, same session across grant and revoke to expose stale caches.
        for weight,ext,allowed in [(1,0,{'READ'}),(2,0,{'READ','USER'}),
                   (2,111,{'READ','USER','EXPORT','EXPORT_VIEW','EXPORT_DETAIL'}),
                   (7,0,{'READ','USER','MANAGE'}),(9,0,set(PERMISSIONS)),(0,0,set())]:
            for k,rid in resources.items():
                if not grant(admin,org,role,k,rid,weight,ext).ok:
                    raise Blocked('Failed to configure expected test grant')
                # DATASOURCE deliberately discards independent export bits; AUTH
                # still implies all weights in the generic permission evaluator.
                expected = allowed if k!='DATASOURCE' or weight>=9 else allowed-{'EXPORT','EXPORT_VIEW','EXPORT_DETAIL'}
                matrix(custom,'custom grant '+str(weight)+'/'+str(ext),k,rid,expected)
                if weight in (1,0):
                    visible(custom,'custom grant '+str(weight),k,rid,weight==1)
                if k in ('PANEL','SCREEN'):
                    canvas_read(custom,'grant '+str(weight),k,rid,weight>0)
                    canvas_read(custom,'grant '+str(weight),k,rid,weight>=7,'snapshot')
                    if weight in (1,7):
                        test_canvas_actions(custom,'grant '+str(weight),k,rid,weight>=7,org)
            if weight==1:
                grant(admin,org,role,'PANEL',resources['PANEL'],9,actor=custom,expect='deny')
        for ext,allowed in [(1,{'READ','USER','EXPORT'}),(10,{'READ','USER','EXPORT_VIEW'}),(100,{'READ','USER','EXPORT_DETAIL'})]:
            if not grant(admin,org,role,'PANEL',resources['PANEL'],2,ext).ok:raise Blocked('Export grant setup')
            matrix(custom,'independent export bits '+str(ext),'PANEL',resources['PANEL'],allowed)
        if not grant(admin,org,role,'PANEL',resources['PANEL'],0).ok:raise Blocked('Export grant revoke')
        # A disposable separate report is safe even if a broken authorization allows deletion.
        deletion_probe=create_canvas(admin,org,'PANEL','delete_probe')
        r=check('custom unauthorized delete','dataVisualization/deleteLogic',
                {'id':deletion_probe,'busiFlag':'dashboard'},custom,expect='deny')
        if r.ok:
            cleanup.remove(('PANEL',deletion_probe,org,'dashboard'))
        else:
            canvas_read(admin,'unauthorized delete left report intact','PANEL',deletion_probe,True)
        # A real org-admin actor, not the system administrator masquerading as one.
        if orgroles:
            rid=as_id(orgroles[0]['id'])
            selected=required('existing org administrators','user/role/selected/1/500',{'rid':rid},admin)
            candidates=[u for u in (selected or {}).get('records',[]) if u.get('enable') is True]
            if candidates:
                oa_uid,oa=create_user(admin,org,rid,'orgadmin')
                identity(oa,'org admin',org,org_admin=True)
                oa_fixture=(oa_uid,oa)
                for k,ident in resources.items():
                    matrix(oa,'org admin no grant',k,ident,set(PERMISSIONS))
                    visible(oa,'org admin',k,ident,True)
                    if k in ('PANEL','SCREEN'):
                        canvas_read(oa,'org admin',k,ident,True)
                matrix(oa,'org admin foreign','PANEL',foreign,set())
                canvas_read(oa,'org admin foreign','PANEL',foreign,False)
                check('org admin foreign switch denied','enterprise/session/switch-org/'+outsider_org,{},oa,expect='deny')
            else:
                skip('organization admin runtime','no existing enabled admin; avoid unremovable last admin fixture')
        else:
            skip('organization admin runtime','no built-in org-admin role')
        def run_extended(dataset,region,secret):
            nonlocal extended_started
            extended_started=True
            from permission_extended import Suite
            Suite(sys.modules[__name__],args,admin,custom,org,role,uid,dataset,region,secret,foreign).run()
        data_policy_test(admin,custom,org,role,resources['DATASET'],args.starrocks_id,as_id(info['id']),
                         oa_fixture,run_extended if args.extended else None)
        required('revoke custom sessions','enterprise/session/user/'+uid+'/revoke-all',{},admin)
        check('revoked custom token','user/info',token=custom,expect='unauth')
    except Blocked as exc:
        skip('remaining runtime scenarios',str(exc))
    except KeyboardInterrupt:
        skip('remaining runtime scenarios','operator interrupted; cleaning recorded fixtures')
    finally:
        for label,t in actors:
            r=request('logout',token=t)
            # A previously revoked session legitimately returns 401.
            record('close '+label+' session',r.ok or (r.status==401 and r.code==20001))
        if admin:
            # Resources first, users second, role third, organization last.
            order={'PANEL':0,'SCREEN':0,'DATASET':0,'DATASOURCE':0,'user':1,'role':2,'org':3}
            for kind,ident,owner,typ in sorted(reversed(cleanup),key=lambda x:order[x[0]]):
                try:
                    wanted=org if kind=='org' else owner
                    if active!=wanted:
                        admin=org_switch(admin,wanted);active=wanted
                    if kind in ('PANEL','SCREEN'):
                        path,body='dataVisualization/deleteLogic',{'id':ident,'busiFlag':typ}
                    elif kind in ('DATASET','DATASOURCE'):
                        path,body=('datasetTree' if kind=='DATASET' else 'datasource')+'/delete',{'id':ident}
                    elif kind=='user':
                        path,body='user/delete/'+ident,{}
                    elif kind=='role':
                        path,body='role/delete/'+ident,{}
                    else:
                        path,body='org/page/delete',{'id':ident}
                    r=check('cleanup '+kind+' '+ident,path,body,admin)
                    if not r.ok:print('RETAINED FIXTURE',kind,ident,flush=True)
                except Blocked:
                    print('RETAINED FIXTURE',kind,ident,flush=True)
                    skip('cleanup '+kind+' '+ident,'cannot switch organization')
            check('administrator logout','logout',token=admin)
    if args.extended and not extended_started:
        from permission_extended import CASES
        for n,name in CASES.items():
            skip('extended '+n,'base fixture did not reach extended suite')
            report_coverage[n]='SKIP'
            print('COVERAGE',n,'SKIP',name,flush=True)
    print('SUMMARY',sum(results),'passed of',len(results),'failed',len(results)-sum(results),flush=True)
    print('INCOMPLETE',', '.join(incomplete) or 'none',flush=True)
    if not args.extended:print('NOT COVERED: actual export files, chart drill/linkage, visitor links, browser rendering, long-running concurrency; use --extended.',flush=True)
    actor_credentials.clear()
    return 1 if not all(results) else 2 if incomplete else 0


if __name__ == '__main__':
    exit_code = 1
    try:
        exit_code = main()
    except KeyboardInterrupt:
        exit_code = 130
        raise
    finally:
        try:
            persist_report(exit_code)
        except (OSError, ValueError, TypeError):
            print('REPORT WRITE FAILED', flush=True)
            if exit_code == 0:
                exit_code = 1
    sys.exit(exit_code)
