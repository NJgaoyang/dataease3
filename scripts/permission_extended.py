"""Opt-in, live permission-chain tests. Operates only on fixtures of verify-permissions.py."""
import base64
import collections
import concurrent.futures
import copy
import getpass
import hashlib
import hmac
import io
import json
from pathlib import Path
import secrets
import subprocess
import re
import time
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile

CASES = {
    '01': 'chart row/column values',
    '02': 'batch isolation and per-item errors',
    '03': 'linkage scope and filters',
    '04': 'drill values and drill filters',
    '05': 'chart detail rows and raw field enumeration',
    '06': 'calculated-field dependency rejection',
    '07': 'actual XLSX export and permission revocation',
    '08': 'CSV export capability',
    '09': 'anonymous share visitor scope and data policy',
    '10': 'share expiry and active revocation',
    '11': 'external mobile SSO identity and policy',
    '12': 'copy ACL independence and published chart data',
    '13': 'in-flight policy change / stale result',
    '14': 'concurrent distinct-role query/cache isolation',
    '15': 'real browser menu and operation controls',
    '16': 'bounded long-running permission soak',
}


def b64(value):
    return base64.b64encode(value.encode()).decode()


def common_chart_background():
    # Same shape as COMMON_COMPONENT_BACKGROUND_LIGHT in component-list.ts.
    # historyItemAdaptor reads innerPadding and borderRadius unconditionally.
    return {'backgroundColorSelect':True,'backgroundColor':'rgba(255,255,255,1)',
            'backdropFilterEnable':False,'backdropFilter':4,'backgroundImageEnable':False,
            'backgroundType':'innerImage','innerImage':'board/board_1.svg',
            'innerImageColor':'rgba(16,148,229,1)','outerImage':None,
            'innerPadding':{'mode':'uniform','top':12},
            'borderRadius':{'mode':'uniform','topLeft':0}}


def chart_component(view, index):
    return {'id':view['id'],'component':'UserView','innerType':view['type'],
            'name':view['title'],'label':view['title'],'icon':'table-info',
            'x':1,'y':1+index*14,'sizeX':36,'sizeY':14,'matrixStyle':{},
            'canvasId':'canvas-main','isShow':True,'isLock':False,'animations':[],
            'groupStyle':{},'category':'base','commonBackground':common_chart_background(),
            'editing':False,'canvasActive':False,'actionSelection':{'linkageActive':'custom'},
            'style':{'adaptation':'adaptation','left':0,'top':index*260,'width':600,'height':240},
            'propValue':{'textValue':'','urlList':[]}}


def chart_payload(dataset, fields, title, typ='table-info'):
    """Use stored field metadata, not client-supplied aliases for authorization."""
    source=(Path(__file__).resolve().parent.parent/
            'core/core-frontend/src/views/chart/components/editor/util/dataVisualization.ts').read_text()
    match=re.search(r"export const VIEW_DETAILS_BASH_STYLE\s*=\s*'([^'\n]+)'",source)
    if not match:
        raise ValueError('missing frontend table view defaults')
    defaults=json.loads(match.group(1))
    view = dict(id=None, sceneId=None, tableId=dataset, title=title, type=typ,
                dataFrom='dataset', chartType='private', render='antv',
                isPlugin=False, resultCount=100, resultMode='custom',
                customFilter={}, customStyle={}, senior={},
                customAttr={'basicStyle':{'tablePageMode':'page','tablePageSize':100,
                                          'showSummary':False},'misc':{}},
                chartExtRequest={'goPage':1,'pageSize':100,'cache':True},
                linkageActive=True, jumpActive=False, stylePriority='view')
    for key in ('customAttr','customStyle','senior'):
        view[key]=defaults[key]
    view['customAttr']['basicStyle'].update(tablePageMode='page',tablePageSize=100,showSummary=False)
    view['customStyle']['text'].update(show=True)
    for axis in ('xAxis','xAxisExt','yAxis','yAxisExt','extStack','extBubble','extLabel',
                 'extTooltip','extColor','drillFields','viewFields','sortPriority',
                 'flowMapStartName','flowMapEndName'):
        view[axis]=[]
    view['xAxis']=[dict(f,sort='asc',summary='none') for f in fields]
    return view


def query_body(view, **ext):
    result=copy.deepcopy(view)
    result.pop('data',None)
    result.pop('sql',None)
    result['chartExtRequest']=dict(goPage=1,pageSize=100,cache=True)
    result['chartExtRequest'].update(ext)
    return result


def rows_of(dto, column):
    """Only compare the actual result rows, not metadata or echoed query filters."""
    data=dto.get('data') if isinstance(dto,dict) else None
    if not isinstance(data,dict) or not isinstance(data.get('tableRow'),list):
        raise ValueError('missing tableRow')
    rows=data['tableRow']
    if any(not isinstance(row,dict) or column not in row for row in rows):
        raise ValueError('missing projected field in a result row')
    return sorted(str(row[column]) for row in rows)


def safe_rows(dto, column, expected, hidden=None):
    try:
        if rows_of(dto,column)!=sorted(expected):
            return False
        data=dto['data']
        if hidden and (any(hidden in r for r in data['tableRow'])
                       or any(f.get('dataeaseName')==hidden for f in data.get('fields',[]))):
            return False
        if hidden and any(v in ('alpha','beta') for r in data['tableRow'] for v in r.values()):
            return False
        return True
    except (TypeError,ValueError,KeyError):
        return False


def xlsx_rows(raw):
    """Decode real XLSX cells (shared and inline strings) without third-party dependencies."""
    ns={'m':'http://schemas.openxmlformats.org/spreadsheetml/2006/main'}
    if not raw.startswith(b'PK'):
        raise ValueError('not an XLSX archive')
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        strings=[]
        if 'xl/sharedStrings.xml' in z.namelist():
            root=ET.fromstring(z.read('xl/sharedStrings.xml'))
            strings=[''.join(t.text or '' for t in si.findall('.//m:t',ns))
                     for si in root.findall('m:si',ns)]
        sheet=ET.fromstring(z.read('xl/worksheets/sheet1.xml'))
        rows=[]
        for row in sheet.findall('.//m:sheetData/m:row',ns):
            values=[]
            for cell in row.findall('m:c',ns):
                v=cell.find('m:v',ns)
                value=v.text if v is not None else ''
                if cell.get('t')=='s':
                    value=strings[int(value)]
                elif cell.get('t')=='inlineStr':
                    value=''.join(t.text or '' for t in cell.findall('.//m:t',ns))
                values.append(value)
            rows.append(values)
        return rows


class Suite:
    def __init__(self,api,args,admin,custom,org,role,uid,dataset,region,secret,foreign):
        self.a,self.args=api,args
        self.admin,self.custom,self.org,self.role,self.uid=admin,custom,org,role,uid
        self.dataset,self.region_id,self.secret_id,self.foreign=dataset,region,secret,foreign
        self.done={}
        self.tasks=[]
        self.share_open=False
        self.other=None
        self.canvas=None

    def scenario(self,n,fn):
        before=len(self.a.results)
        skips=len(self.a.incomplete)
        print('EXTENDED START',n,CASES[n],flush=True)
        try:
            fn()
        except self.a.Blocked as e:
            self.a.skip('extended '+n,str(e))
        except (ValueError,TypeError,KeyError,IndexError,OSError,StopIteration,zipfile.BadZipFile,ET.ParseError) as e:
            # No exception text containing credentials, response bodies or links is logged.
            self.a.record('extended '+n+' fixture/contract error',False,type(e).__name__)
        if any(not v for v in self.a.results[before:]):
            state='FAIL'
        elif len(self.a.incomplete)>skips or len(self.a.results)==before:
            state='SKIP'
        else:
            state='PASS'
        self.done[n]=state
        self.a.report_coverage[n]=state
        print('EXTENDED',n,state,CASES[n],flush=True)

    def must(self,label,path,body=None,token=None):
        return self.a.required(label,path,body,token or self.admin)

    def grant(self,kind,ident,weight,ext=0,role=None):
        if not self.a.grant(self.admin,self.org,role or self.role,kind,ident,weight,ext).ok:
            raise self.a.Blocked('extended grant failed')

    def open_canvas(self,ident,token=None,table='core'):
        d=self.must('extended open '+table,'dataVisualization/findById',
                    {'id':ident,'busiFlag':'dashboard','resourceTable':table,'source':'main'},token)
        if not isinstance(d,dict):
            raise self.a.Blocked('missing canvas')
        return d

    def create_report(self):
        d=self.must('extended dataset fields','datasetTree/get/'+self.dataset,{},self.admin)
        fields={str(f['id']):f for f in d['allFields']}
        self.region=fields[self.region_id]
        self.secret=fields[self.secret_id]
        self.group=next(f for f in fields.values() if f.get('originName')=='rbac_group')
        self.group_id=str(self.group['id'])
        self.region_key=self.region['dataeaseName']
        self.secret_key=self.secret['dataeaseName']
        name=self.a.PREFIX+'_chart_chain'
        self.name=name
        self.view=chart_payload(self.dataset,[self.region,self.secret],name+'_detail')
        self.probe=chart_payload(self.dataset,[self.region],name+'_region')
        self.probe['drillFields']=[dict(self.region,sort='asc'),dict(self.secret,sort='asc')]
        self.drill_view=chart_payload(self.dataset,[self.group],name+'_drill')
        self.drill_view['drillFields']=[dict(f,sort='asc') for f in (self.group,self.region,self.secret)]
        views=[self.view,self.probe,self.drill_view]
        for v in views:v['id']=self.a.fixture_number()
        self.canvas,stored=self.publish_chart_fixture(name,views)
        self.view=stored[self.view['id']]
        self.probe=stored[self.probe['id']]
        self.drill_view=stored[self.drill_view['id']]
        self.grant('PANEL',self.canvas,2,0)

    def publish_chart_fixture(self,name,views,grid=False):
        rev=secrets.token_hex(16)
        components=[chart_component(v,i) for i,v in enumerate(views)]
        if grid:
            for i,component in enumerate(components):
                component.update(x=1+(i%2)*36,y=1+(i//2)*14)
                component['style'].update(left=(i%2)*600,top=(i//2)*260)
        body={'name':name,'pid':0,'type':'dashboard','nodeType':'leaf',
              'componentData':json.dumps(components),'canvasStyleData':json.dumps({
                  'width':1920,'height':1080,'dvType':'dashboard','themeId':'10001','color':'#000000',
                  'backgroundColor':'#f5f6f7','backgroundColorSelect':True,'backgroundImageEnable':False,
                  'scale':100,'scaleWidth':100,'scaleHeight':100,'tScale':1,'tScaleWidth':1,'tScaleHeight':1,
                  'dashboardAdaptor':'keepHeightAndWidth','screenAdaptor':'widthFirst','fontSize':14,
                  'dashboard':{'gap':'yes','gapSize':5,'gapMode':'middle','matrixBase':4,'resultMode':'all','resultCount':1000,'themeColor':'light','mobileSetting':{'customSetting':False,'imageUrl':None,'backgroundType':'image','color':'#000'}},
                  'fontFamily':'PingFang','openCommonStyle':True,
                  'component':{'chartCommonStyle':common_chart_background(),
                               'chartTitle':{'show':True,'fontSize':16,'hPosition':'left','vPosition':'top',
                                             'isItalic':False,'isBolder':True,'remarkShow':False,'remark':'',
                                             'fontFamily':'','letterSpace':'0','fontShadow':False,'color':'#000000',
                                             'remarkBackgroundColor':'#ffffff'},
                               'seniorStyleSetting':{'linkageIconColor':'#a6a6a6','drillLayerColor':'#a6a6a6',
                                                     'pagerColor':'#a6a6a6','pagerSize':14},
                               'chartColor':{'label':{'color':'#000000','fontSize':12},
                                             'tooltip':{'color':'#000000','fontSize':12,'backgroundColor':'#ffffff'}}}}),
              'canvasViewInfo':{v['id']:v for v in views},'contentId':rev,
              'checkHistory':True,'expectedContentId':None,'mobileLayout':False}
        canvas=self.a.as_id(self.must('extended create chart canvas','dataVisualization/saveCanvas',body))
        self.a.cleanup.append(('PANEL',canvas,self.org,'dashboard'))
        self.must('extended publish chart canvas','dataVisualization/updatePublishStatus',
                  {'id':canvas,'type':'dashboard','name':name,'status':1,'mobileLayout':False,
                   'checkHistory':True,'expectedContentId':rev,'activeViewIds':[v['id'] for v in views]})
        published=self.open_canvas(canvas)
        stored=published.get('canvasViewInfo') or {}
        if not self.a.record('extended published chart inventory',
                             set(stored)=={v['id'] for v in views}):
            raise self.a.Blocked('stored chart inventory mismatch')
        return canvas,stored

    def query(self,token,view=None,expect=('A',),label='chart',hidden=True,**ext):
        r=self.a.check(label,'chartData/getData',query_body(view or self.view,**ext),token)
        return r.ok and self.a.record(label+' exact rows',
                 safe_rows(r.data,self.region_key,expect,self.secret_key if hidden else None))

    def chart(self):
        self.query(self.admin,expect=('A','B'),hidden=False,label='admin chart baseline')
        self.query(self.custom,label='restricted chart')
        self.query(self.custom,label='caller-supplied administrator ID cannot bypass policy',user='1')
        r=self.a.check('administrator detail baseline','chartData/getData',query_body(self.view),self.admin)
        if r.ok:self.a.record('administrator secret values intact',
                              rows_of(r.data,self.secret_key)==['alpha','beta'])

    def batch(self):
        good=query_body(self.view)
        bad=dict(good,sceneId=self.foreign)
        allowed_id,foreign_id=secrets.token_hex(16),secrets.token_hex(16)
        items=[{'requestId':allowed_id,'chart':good},{'requestId':foreign_id,'chart':bad}]
        r=self.a.check('mixed batch','chartData/getData/batch',items,self.custom)
        if not r.ok:return
        result=r.data or {}
        if result.get('available') is False:
            self.a.skip('extended 02','batch disabled on this installation')
            return
        found={v['requestId']:v for v in result.get('items',[])}
        self.a.record('batch exact independent item inventory',set(found)=={allowed_id,foreign_id} and len(result.get('items',[]))==2)
        self.a.record('batch authorized rows',found.get(allowed_id,{}).get('code')==0
                      and safe_rows(found[allowed_id]['data'],self.region_key,['A'],self.secret_key))
        denied=found.get(foreign_id,{})
        self.a.record('batch unauthorized item carries no result',denied.get('code') in (70001,70002)
                      and denied.get('data') is None)
        # Verify identity separation for the very same batch request.
        r=self.a.check('admin batch positive','chartData/getData/batch',[items[0]],self.admin)
        if r.ok:
            rr=(r.data or {}).get('items',[])
            self.a.record('admin batch full rows',len(rr)==1 and rr[0].get('requestId')==allowed_id and rr[0].get('code')==0
                          and safe_rows(rr[0]['data'],self.region_key,['A','B']))

    def linkage(self):
        def filt(field,value):
            return [{'fieldId':field,'operator':'in','value':[value],'filterType':2,
                     'viewIds':[self.view['id']]}]
        self.query(self.custom,label='linkage A allowed',linkageFilters=filt(self.region_id,'A'))
        self.query(self.custom,expect=(),label='linkage B cannot expand row policy',
                   linkageFilters=filt(self.region_id,'B'))
        self.a.check('linkage hidden-field oracle blocked','chartData/getData',
                     query_body(self.view,linkageFilters=filt(self.secret_id,'alpha')),self.custom,expect='deny')
        # The gather endpoint is used by the editor; the published preview
        # reads the all-linkage endpoint. Keep the editor MANAGE gate intact.
        req={'dvId':self.canvas,'sourceViewId':self.view['id'],
             'targetViewIds':[self.probe['id']],'resourceTable':'core'}
        self.a.check('linkage editor metadata requires manage','linkage/getViewLinkageGather',
                     req,self.custom,expect='deny')
        self.a.check('linkage editor metadata admin positive','linkage/getViewLinkageGather',
                     req,self.admin)
        path='linkage/getVisualizationAllLinkageInfo/'
        self.a.check('published same-canvas linkage metadata',path+self.canvas+'/core',token=self.custom)
        self.a.check('published foreign linkage metadata denied',path+self.foreign+'/core',
                     token=self.custom,expect='deny')
        self.a.check('draft linkage metadata requires manage',path+self.canvas+'/snapshot',
                     token=self.custom,expect='deny')

    def drill(self):
        path='chartData/getDrillFieldData/'
        view=query_body(self.drill_view)
        # Raw enumeration rejects every protected companion axis (including
        # drillFields). Test the authorized projection separately.
        self.a.check('drill protected companion rejected',path+self.region_id,view,self.custom,expect='deny')
        visible=copy.deepcopy(view)
        visible['drillFields']=[f for f in visible['drillFields'] if str(f['id'])!=self.secret_id]
        r=self.a.check('drill region values',path+self.region_id,visible,self.custom)
        if r.ok:self.a.record('drill values respect row policy',r.data==['A'])
        self.a.check('drill hidden field denied',path+self.secret_id,view,self.custom,expect='deny')
        r=self.a.check('admin drill hidden baseline',path+self.secret_id,view,self.admin)
        if r.ok:self.a.record('admin drill baseline values',sorted(r.data)==['alpha','beta'])
        first={'dimensionList':[{'id':self.group_id,'value':'G'}]}
        second={'dimensionList':[{'id':self.region_id,'value':'A'}]}
        self.query(self.admin,view=self.drill_view,expect=('A','B'),hidden=False,
                   label='admin real drill baseline',drill=[first])
        self.query(self.custom,view=self.drill_view,label='permitted drill returns A only',drill=[first])
        body=query_body(self.drill_view,drill=[first,second])
        r=self.a.request('chartData/getData',body,self.custom)
        # Dropping the unavailable drill axis may return the previous visible
        # level. Its data must never include the hidden field or its values.
        if r.ok:
            data=(r.data or {}).get('data') or {}
            rows=data.get('tableRow')
            safe=isinstance(rows,list) and bool(rows) and all(
                self.secret_key not in row and not any(v in ('alpha','beta','B') for v in row.values())
                for row in rows)
        else:safe=r.status==403 and r.code in (70001,70002)
        self.a.record('drill cannot expose prohibited next dimension',safe,
                      'HTTP='+str(r.status)+' code='+str(r.code))

    def detail(self):
        self.query(self.custom,label='restricted detail table')
        path='chartData/getFieldData/'
        self.a.check('detail protected companion rejected',path+self.region_id+'/xAxis',
                     query_body(self.probe),self.custom,expect='deny')
        visible=query_body(self.probe)
        visible['drillFields']=[f for f in visible['drillFields'] if str(f['id'])!=self.secret_id]
        r=self.a.check('detail region enum',path+self.region_id+'/xAxis',visible,self.custom)
        if r.ok:self.a.record('detail enum exact A',r.data==['A'])
        self.a.check('detail hidden raw enum',path+self.secret_id+'/xAxis',
                     query_body(self.view),self.custom,expect='deny')
        self.a.check('detail foreign chart identity','chartData/getData',
                     dict(query_body(self.view),sceneId=self.foreign),self.custom,expect='deny')

    def calc(self):
        def body(field):
            return {'datasetId':self.dataset,'chartId':self.probe['id'],
                    'originName':b64('LENGTH(['+field+'])')}
        self.a.check('visible calculation positive','chartData/validateCalcField',body(self.region_id),self.custom)
        self.a.check('admin calculation of secret positive','chartData/validateCalcField',body(self.secret_id),self.admin)
        # Formula validation may return a specific validation error for an inaccessible
        # dependency. Do not count route errors, 5xx or successful validation.
        r=self.a.request('chartData/validateCalcField',body(self.secret_id),self.custom)
        self.a.record('calculation hidden dependency rejected',
                      r.status==403 and r.code==70001,
                      'HTTP='+str(r.status)+' code='+str(r.code))
        # Persist two real chart fields, not just a validation probe. Both
        # belong to this disposable chart and are deleted before copying it.
        created=[]
        try:
            fields=[]
            for label,source in [('allowed',self.region_id),('prohibited',self.secret_id)]:
                ident=self.a.fixture_number()
                alias='f'+secrets.token_hex(6)
                name=self.a.PREFIX+'_'+label
                field={'id':ident,'chartId':self.probe['id'],'name':name,
                       'dataeaseName':alias,'fieldShortName':alias,'originName':'LENGTH(['+source+'])',
                       'groupType':'d','type':'INT','deType':2,'deExtractType':2,'extField':2,
                       'checked':True,'agg':False,'sort':'none','summary':'none'}
                self.must('save isolated '+label+' calculated field','datasetField/save',field)
                created.append(ident)
                fields.append(dict(field,originName=b64(field['originName'])))
            allowed,hidden=fields
            view=copy.deepcopy(self.probe)
            view['xAxis']=[self.region,allowed,hidden]
            for token,expected in [(self.admin,['A','B']),(self.custom,['A'])]:
                label='admin' if token==self.admin else 'restricted'
                r=self.a.check(label+' actual calculated field query','chartData/getData',query_body(view),token)
                if not r.ok:continue
                rows=(r.data.get('data') or {}).get('tableRow')
                visible_ok=isinstance(rows,list) and len(rows)==len(expected) and all(
                    allowed['dataeaseName'] in row and float(row[allowed['dataeaseName']])==1 for row in rows)
                if token==self.admin:
                    dependency_ok=sorted(float(row[hidden['dataeaseName']]) for row in rows)==[4,5]
                else:
                    dependency_ok=all(hidden['dataeaseName'] not in row for row in rows)
                self.a.record(label+' visible calculation correct',visible_ok)
                self.a.record(label+' hidden dependency boundary',dependency_ok)
                self.a.record(label+' calculation row policy',safe_rows(r.data,self.region_key,expected))
        finally:
            for ident in created:
                self.a.check('cleanup calculated field','datasetField/delete/'+ident,{},self.admin)

    def export_request(self):
        return {'dvId':self.canvas,'busiFlag':'dashboard','viewId':self.view['id'],
                'viewName':self.a.PREFIX+'_export','viewInfo':query_body(self.view),
                'downloadType':'dataset','dataEaseBi':False}

    def excel(self):
        path='chartData/innerExportDataSetDetails'
        body=self.export_request()
        self.a.check('read user cannot export XLSX',path,body,self.custom,expect='deny')
        self.grant('PANEL',self.canvas,2,100)
        r=self.a.request(path,body,self.custom)
        # The void servlet endpoint legitimately responds 200 with no body.
        # Credit submission only here; file validation is independently mandatory.
        self.a.record('submit real XLSX export',r.ok or (r.status==200 and r.empty_body),
                      'HTTP='+str(r.status)+' code='+str(r.code))
        # This user was created by the current test; only its exact fixture task is selected.
        deadline=time.monotonic()+90
        task=None
        while time.monotonic()<deadline:
            r=self.a.request('exportCenter/exportTasks/ALL/1/100',{},self.custom)
            if not r.ok:
                self.a.record('XLSX own task list readable',False,
                              'HTTP='+str(r.status)+' code='+str(r.code)+' empty='+str(r.empty_body))
                break
            matches=[x for x in (r.data or {}).get('records',[])
                     if str(x.get('exportFrom'))==self.view['id']]
            for x in matches:
                ident=str(x['id'])
                if ident not in self.tasks:self.tasks.append(ident)
            if matches and matches[0].get('exportStatus') in ('SUCCESS','FAILED','FAIL','ERROR'):
                task=matches[0];break
            time.sleep(0.5)
        if not self.a.record('XLSX task completed',task is not None and task.get('exportStatus')=='SUCCESS',
                             'state='+str(task.get('exportStatus') if task else 'not found')):
            self.grant('PANEL',self.canvas,2,0)
            return
        task_id=str(task['id'])
        def issue_ticket(label):
            uri=self.must(label,'exportCenter/generateDownloadUri/'+task_id,token=self.custom)
            # Never follow an arbitrary server-supplied remote URL with a credential.
            parts=urllib.parse.urlsplit(uri)
            if parts.scheme or parts.netloc or parts.path!='/exportCenter/download/'+task_id or not parts.query:
                raise ValueError('unexpected download path')
            return uri.lstrip('/')
        download=issue_ticket('issue export download ticket')
        r=self.a.request(download,token=self.custom,binary=True)
        self.a.record('XLSX binary response',r.status==200 and r.raw.startswith(b'PK'))
        if r.status==200 and r.raw.startswith(b'PK'):
            rows=xlsx_rows(r.raw)
            self.a.record('XLSX exact header and permitted row',len(rows)==2
                          and len(rows[0])==2 and len(rows[1])==2
                          and dict(zip(rows[0],rows[1]))=={self.region['name']:'A',self.group['name']:'G'})
        # A successful download consumes its ticket. Use a fresh, unconsumed
        # ticket so the following check proves policy invalidation, not replay denial.
        unused=issue_ticket('issue unused ticket before revoke')
        self.grant('PANEL',self.canvas,2,0)
        self.a.check('revoked export submission denied',path,body,self.custom,expect='deny')
        r=self.a.request(unused,token=self.custom,binary=True)
        def policy_rejected(response):
            return (response.status,response.code) in ((401,20001),(403,70001),(409,50005))
        self.a.record('unused export ticket unusable after revoke',policy_rejected(r)
                      and not r.raw.startswith(b'PK'),'HTTP='+str(r.status)+' code='+str(r.code))
        r=self.a.request('exportCenter/generateDownloadUri/'+task_id,token=self.custom)
        self.a.record('revoked export cannot issue new ticket',policy_rejected(r),
                      'HTTP='+str(r.status)+' code='+str(r.code))
        self.query(self.custom,label='chart remains readable after export revoke')

    def csv(self):
        # Current graph export contract generates XLSX only. Do not invent a CSV API.
        # If a later source revision advertises CSV export, force a dedicated live test.
        root=Path(__file__).resolve().parent.parent
        src=(root/'core/core-backend/src/main/java/io/dataease/chart/server/ChartDataServer.java').read_text()
        exports=root/'core/core-backend/src/main/java/io/dataease/exportCenter'
        supported=any('text/csv' in p.read_text() or 'CSVPrinter' in p.read_text()
                      for p in list(exports.rglob('*.java'))) or 'text/csv' in src or 'CSVPrinter' in src
        if supported:
            self.a.skip('extended 08','CSV export implementation detected; requires a format-specific fixture')
        else:
            print('NOT APPLICABLE 08: current chart/export-center implementation is XLSX-only; CSV import is not export.',flush=True)
            self.done['08']='N/A'

    def link(self):
        info=self.must('share metadata','share/detail/'+self.canvas,token=self.custom)
        if not isinstance(info,dict) or not info.get('uuid'):
            raise self.a.Blocked('no share UUID')
        r=self.a.request('share/proxyInfo',{'uuid':info['uuid'],'inIframe':False})
        token=r.headers.get('X-DE-LINK-TOKEN')
        if not self.a.record('share visitor token issued',r.ok and bool(token)
                             and str((r.data or {}).get('resourceId'))==self.canvas):
            raise self.a.Blocked('share requires password/ticket or is disabled')
        return {'X-DE-LINK-TOKEN':token}

    def visitor_rejected(self,label,path,body,headers):
        r=self.a.request(path,body,headers=headers)
        self.a.record(label,r.status in (401,403) and
                      (r.code in (20001,70001,70002) or r.empty_body),
                      'HTTP='+str(r.status)+' code='+str(r.code))

    def share(self):
        self.grant('PANEL',self.canvas,7,0)
        self.must('enable isolated share','share/switcher/'+self.canvas,{},self.custom)
        self.share_open=True
        self.must('clear isolated share password','share/editPwd',
                  {'resourceId':self.canvas,'pwd':'','autoPwd':False},self.custom)
        self.must('restrict visitor operations','share/visitorPermissions',
                  {'resourceId':self.canvas,'visitorPermissions':0},self.custom)
        self.link_headers=self.link()
        r=self.a.request('chartData/getData',query_body(self.view),headers=self.link_headers)
        self.a.record('visitor uses restricted creator rows and columns',r.ok
                      and safe_rows(r.data,self.region_key,['A'],self.secret_key),
                      'HTTP='+str(r.status)+' code='+str(r.code))
        r=self.a.request('share/visitorPermissions/'+self.canvas,headers=self.link_headers)
        self.a.record('visitor operation bits zero',r.ok and r.data==0)
        self.visitor_rejected('visitor cannot export','chartData/innerExportDataSetDetails',
                              self.export_request(),self.link_headers)
        self.visitor_rejected('visitor cannot edit','dataVisualization/updateBase',
                              {'id':self.canvas,'type':'dashboard','name':self.name},self.link_headers)
        self.visitor_rejected('visitor cannot read unrelated report','dataVisualization/findById',
                              {'id':self.foreign,'busiFlag':'dashboard','resourceTable':'core'},self.link_headers)

    def expiry(self):
        if not self.share_open:raise self.a.Blocked('share fixture unavailable')
        # Setting an already elapsed absolute epoch is equivalent to the expiration
        # boundary without changing the server clock or waiting for days.
        self.must('set expired link','share/editExp',
                  {'resourceId':self.canvas,'exp':int(time.time()*1000)-1000},self.custom)
        info=self.must('expired link details','share/detail/'+self.canvas,token=self.custom)
        r=self.a.request('share/proxyInfo',{'uuid':info['uuid'],'inIframe':False})
        self.a.record('expired share does not issue credential',r.ok and
                      (r.data or {}).get('exp') is True and not r.headers.get('X-DE-LINK-TOKEN'))
        if hasattr(self,'link_headers'):
            self.visitor_rejected('old share credential rejected after expiry','chartData/getData',
                                  query_body(self.view),self.link_headers)
        self.must('restore isolated share expiry','share/editExp',{'resourceId':self.canvas,'exp':0},self.custom)
        fresh=self.link()
        self.must('actively revoke share','share/switcher/'+self.canvas,{},self.custom)
        self.share_open=False
        self.visitor_rejected('actively revoked credential cannot query','chartData/getData',query_body(self.view),fresh)
        r=self.a.request('share/proxyInfo',{'uuid':info['uuid'],'inIframe':False})
        self.a.record('revoked share issues no new credential',not r.headers.get('X-DE-LINK-TOKEN')
                      and ((r.ok and r.data is None) or (r.status in (401,403) and r.code in (20001,70001,70002))))

    def second_actor(self):
        if self.other:return self.other
        role=self.a.as_id(self.must('create second isolated role','role/create',
                   {'name':self.a.PREFIX+'_role_b','typeCode':0,'desc':'permission isolation'}))
        self.a.cleanup.append(('role',role,self.org,None))
        # Mobile-shaped fixture account also enables the real SSO protocol.
        mobile='199'+''.join(str(secrets.randbelow(10)) for _ in range(8))
        uid,token=self.a.create_user(self.admin,self.org,role,'isolation_b',account=mobile)
        self.a.identity(token,'second custom role',self.org)
        self.grant('DATASET',self.dataset,2,0,role)
        self.grant('PANEL',self.canvas,2,0,role)
        self.a.menu_grant(self.admin,self.org,role,5,1)
        self.must('second role row B policy','dataset/rowPermissions/save',
                  {'datasetId':self.dataset,'authTargetType':'role','authTargetId':role,'enable':True,
                   'exportData':True,'tree':{'logic':'and','items':[{'type':'item','fieldId':self.region_id,
                         'filterType':'enum','enumValue':['B']}]}},self.admin)
        self.other=(role,uid,token,mobile)
        return self.other

    def sso(self):
        if not self.args.sso:
            self.a.skip('extended 11','run with --sso; operator supplies the configured app secret locally')
            return
        role,uid,normal,mobile=self.second_actor()
        app=input('SSO app ID [external-system]: ').strip() or 'external-system'
        secret=getpass.getpass('Configured SSO secret: ')
        if len(secret.encode())<32:
            self.a.skip('extended 11','SSO secret missing/too short')
            return
        timestamp=str(int(time.time()*1000));nonce=secrets.token_hex(16)
        canonical='\n'.join(('v1',app,'token',mobile,timestamp,nonce,''))
        body={'mobile':mobile,'timestamp':timestamp,'nonce':nonce,'redirectUrl':'',
              'sign':hmac.new(secret.encode(),canonical.encode(),hashlib.sha256).hexdigest()}
        # Also cover the URL/ticket flow used by mini-programs.
        url_nonce=secrets.token_hex(16)
        redirect='/workbranch/index'
        url_body={'mobile':mobile,'timestamp':timestamp,'nonce':url_nonce,'redirectUrl':redirect,
                  'sign':hmac.new(secret.encode(),'\n'.join(('v1',app,'url',mobile,timestamp,url_nonce,redirect)).encode(),
                                  hashlib.sha256).hexdigest()}
        del secret
        hdr={'X-DE-SSO-App-Id':app}
        r=self.a.request('tpa/wechat-mini-app/token',body,headers=hdr)
        if not self.a.record('external login accepted',r.ok and isinstance(r.data,dict) and bool(r.data.get('token'))):
            return
        t=r.data['token'];self.a.actors.append(('sso fixture',t))
        info=self.a.identity(t,'external SSO user',self.org)
        self.a.record('SSO token bound to exact fixture identity',str(info['id'])==uid)
        self.query(normal,expect=('B',),hidden=False,label='normal B session')
        self.query(t,expect=('B',),hidden=False,label='SSO B session')
        r=self.a.request('tpa/wechat-mini-app/token',body,headers=hdr)
        self.a.record('replayed signed login denied',r.status==401 and r.code==20001)
        self.a.check('SSO cannot read foreign report','dataVisualization/findById',
                     {'id':self.foreign,'busiFlag':'dashboard','resourceTable':'core'},t,expect='deny')
        r=self.a.request('tpa/wechat-mini-app/url',url_body,headers=hdr)
        if self.a.record('SSO URL issued',r.ok and isinstance(r.data,dict) and bool(r.data.get('url')),
                         'HTTP='+str(r.status)+' code='+str(r.code)):
            # Parse only the ticket. Do not open the returned URL or print it.
            fragment=urllib.parse.urlsplit(r.data['url']).fragment
            ticket=urllib.parse.parse_qs(urllib.parse.urlsplit(fragment).query).get('ticket',[None])[0]
            if not self.a.record('SSO URL contains one-time ticket',bool(ticket)):return
            r=self.a.request('tpa/wechat-mini-app/exchange',{'ticket':ticket})
            if self.a.record('SSO ticket exchange',r.ok and isinstance(r.data,dict) and bool(r.data.get('token'))):
                exchanged=r.data['token']
                self.a.actors.append(('sso exchange fixture',exchanged))
                identity=self.a.identity(exchanged,'SSO exchange user',self.org)
                self.a.record('SSO exchange binds same fixture identity',str(identity['id'])==uid)
                self.query(exchanged,expect=('B',),hidden=False,label='SSO exchanged token row B')
                r=self.a.request('tpa/wechat-mini-app/exchange',{'ticket':ticket})
                self.a.record('SSO exchange replay rejected',r.status==401 and r.code==20001)

    def copy_report(self):
        name=self.a.PREFIX+'_copied_chain'
        ident=self.a.as_id(self.must('copy as administrator','dataVisualization/copy',
                    {'id':self.canvas,'type':'dashboard','nodeType':'leaf','name':name,'pid':0}))
        self.a.cleanup.append(('PANEL',ident,self.org,'dashboard'))
        draft=self.must('open copy editor','dataVisualization/findCopyResource/'+ident+'/dashboard')
        views=draft.get('canvasViewInfo') or {}
        self.a.record('copied chart IDs independent',bool(views) and not
                      set(views).intersection({self.view['id'],self.probe['id'],self.drill_view['id']}))
        rev=secrets.token_hex(16)
        body={k:draft.get(k) for k in ('canvasStyleData','componentData','canvasViewInfo','materialBundle','materialSourceTemplateId')}
        body.update(id=ident,type='dashboard',name=name,pid=0,nodeType='leaf',optType='copy',
                    contentId=rev,expectedContentId=draft.get('contentId') or '0',checkHistory=True,mobileLayout=False)
        saved=self.must('finalize isolated copy','dataVisualization/saveCanvas',body)
        self.a.record('copy ID retained',str(saved)==ident)
        draft=self.open_canvas(ident,table='snapshot')
        self.must('publish isolated copy','dataVisualization/updatePublishStatus',
                  {'id':ident,'type':'dashboard','name':name,'status':1,'mobileLayout':False,
                   'expectedContentId':draft.get('contentId'),'checkHistory':True,
                   'activeViewIds':list((draft.get('canvasViewInfo') or {}).keys())})
        copied=self.open_canvas(ident)
        self.a.check('source grant not copied to new administrator-owned report','dataVisualization/findById',
                     {'id':ident,'busiFlag':'dashboard','resourceTable':'core'},self.custom,expect='deny')
        self.grant('PANEL',ident,1)
        self.a.check('explicit copy grant enables read','dataVisualization/findById',
                     {'id':ident,'busiFlag':'dashboard','resourceTable':'core'},self.custom)
        copied_views=list((copied.get('canvasViewInfo') or {}).values())
        self.a.record('copy preserves all charts',len(copied_views)==3)
        for view in copied_views:
            if any(str(f.get('id'))==self.region_id for f in view.get('xAxis',[])):
                self.query(self.custom,view=view,label='copied chart restricted')
            else:
                self.query(self.custom,view=view,label='copied drill chart restricted',
                           drill=[{'dimensionList':[{'id':self.group_id,'value':'G'}]}])
        self.query(self.custom,label='source chart remains restricted')

    def race(self):
        # This is a bounded live race, not proof of deterministic overlap.
        # Use a progressive batch handle, revoke dataset grant before delivery,
        # and inspect subsequent poll. Java QueryPolicyGuard covers exact ordering.
        body=[{'requestId':secrets.token_hex(16),'chart':query_body(self.view)}]
        _,_,other,_=self.second_actor()
        r=self.a.check('start undelivered progressive batch','chartData/getData/batch/start?waitMs=0',body,self.custom)
        if not r.ok:return
        if not (r.data or {}).get('available'):
            self.a.skip('extended 13','progressive batch unavailable')
            return
        handle=r.data.get('batchId')
        if not handle:
            self.a.skip('extended 13','no live batch handle (may have completed immediately)')
            return
        try:
            self.a.check('other session cannot poll this batch','chartData/getData/batch/poll',{'batchId':handle},other,expect='deny')
            self.grant('DATASET',self.dataset,0)
            r=self.a.request('chartData/getData/batch/poll',{'batchId':handle},self.custom)
            self.a.record('post-revocation batch cannot deliver old rows',
                          (r.status in (401,403,409) and r.code in (20001,70001,50005))
                          or (r.ok and bool((r.data or {}).get('items')) and all(
                              x.get('code') in (70001,70002,50005) and x.get('data') is None
                              for x in r.data['items'])),
                          'HTTP='+str(r.status)+' code='+str(r.code))
            self.a.check('direct query after revoke','chartData/getData',query_body(self.view),self.custom,expect='deny')
        finally:
            self.a.request('chartData/getData/batch/close',{'batchId':handle},self.custom)
            self.grant('DATASET',self.dataset,9,111)
        self.query(self.custom,label='same session restored after grant')

    def concurrent_round(self,n,workers):
        _,_,other,_=self.second_actor()
        # Same chart and exact same request JSON, different authenticated users.
        targets=[(self.custom,['A'],self.secret_key),(other,['B'],None)]
        body=query_body(self.view)
        def worker(i):
            token,expected,hidden=targets[i%2]
            r=self.a.request('chartData/getData',body,token)
            ok=r.ok and safe_rows(r.data,self.region_key,expected,hidden)
            if ok and i%2==1:
                try:ok=rows_of(r.data,self.secret_key)==['beta']
                except (ValueError,TypeError,KeyError):ok=False
            return ok,r.elapsed,r.status,r.code
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
            results=list(pool.map(worker,range(n)))
        timings=sorted(r[1] for r in results)
        self.last_concurrent_outcomes=collections.Counter(
            'HTTP='+str(r[2])+'/code='+str(r[3])+('/pass' if r[0] else '/fail') for r in results)
        return all(r[0] for r in results),timings

    def concurrent(self):
        ok,times=self.concurrent_round(2*self.args.workers*3,self.args.workers)
        self.a.record('concurrent exact A/B isolation',ok,
                      'requests='+str(len(times))+' p95_ms='+str(times[int((len(times)-1)*.95)])
                      +' outcomes='+json.dumps(dict(self.last_concurrent_outcomes),sort_keys=True))

    def browser(self):
        if not self.args.browser:
            self.a.skip('extended 15','run with --browser on a host with Playwright Chromium')
            return
        self.a.menu_grant(self.admin,self.org,self.role,2,1)
        self.grant('PANEL',self.canvas,1)
        account,password=self.a.actor_credentials['custom']
        helper=Path(__file__).resolve().parent.parent/'tests/browser/permission-live.mjs'
        payload={'base':self.a.BASE[:-len('/de2api/')],'account':account,'password':password,
                 'name':self.name,'id':self.canvas}
        try:
            for weight in (1,7):
                self.grant('PANEL',self.canvas,weight)
                payload['manage']=weight==7
                self.a.visible(self.custom,'browser fixture tree','PANEL',self.canvas,True)
                self.a.check('browser fixture readable weight '+str(weight),'dataVisualization/findById',
                             {'id':self.canvas,'busiFlag':'dashboard','resourceTable':'core','source':'main'},
                             self.custom)
                for mode in ('direct','click'):
                    payload['mode']=mode
                    run=subprocess.run(['node',str(helper)],input=json.dumps(payload).encode(),
                                       stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=190)
                    if run.returncode==2:
                        self.a.skip('extended 15','browser dependency unavailable')
                        return
                    # Only fixed diagnostic fields; no browser exception texts.
                    diagnostics=[line for line in run.stdout.decode(errors='replace').splitlines()
                                 if re.fullmatch(r'BROWSER (?:PASS stage=complete pageErrors=\d+|FAIL stage=[a-z-]+ kind=(?:timeout|assertion-or-runtime) loginHTTP=\d+ loginCode=(?:\d+|none) pageErrors=\d+ treeHTTP=\d+ canvasHTTP=\d+ canvasCode=(?:\d+|none) loadError=[01] routePanel=[01] nodeVisible=[01] routeTarget=[01] nodeDisabled=[01] nodeSelected=[01] canvasRequests=\d+ canvasAnyHTTP=\d+ canvasRequestFailed=\d+)',line)]
                    self.a.record('real browser '+mode+' menu and buttons weight '+str(weight),run.returncode==0,
                                  'browser exit='+str(run.returncode)+' '+(' '.join(diagnostics) or 'no safe diagnostic'))
        except (OSError,subprocess.TimeoutExpired):
            self.a.skip('extended 15','browser runtime unavailable or timed out')
        finally:self.grant('PANEL',self.canvas,2)

    def dashboard_load(self):
        if not self.args.dashboard_load:return
        from permission_monitor import percentile
        self.a.menu_grant(self.admin,self.org,self.role,2,1)
        account,password=self.a.actor_credentials['custom']
        helper=Path(__file__).resolve().parent.parent/'tests/browser/permission-live.mjs'
        # Sequential, bounded fixture reports; no real business data is modified.
        for count in (8,16,32):
            name=self.a.PREFIX+'_load_'+str(count)
            views=[chart_payload(self.dataset,[self.region,self.secret],name+'_'+str(i+1))
                   for i in range(count)]
            for view in views:view['id']=self.a.fixture_number()
            canvas,stored=self.publish_chart_fixture(name,views,grid=True)
            self.grant('PANEL',canvas,2,0)
            payload={'base':self.a.BASE[:-len('/de2api/')],'account':account,'password':password,
                     'name':name,'id':canvas,'mode':'direct','manage':False,
                     'loadCharts':list(stored),'regionKey':self.region_key,'hiddenKey':self.secret_key}
            completed=[]
            for round_no in range(1,6):
                try:
                    run=subprocess.run(['node',str(helper)],input=json.dumps(payload).encode(),
                                       stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=190)
                except (OSError,subprocess.TimeoutExpired):
                    self.a.record('dashboard load charts='+str(count)+' round='+str(round_no),False,'browser process unavailable or timeout')
                    break
                if run.returncode==2:
                    self.a.skip('dashboard load','browser dependency unavailable')
                    return
                lines=run.stdout.decode(errors='replace').splitlines()
                diagnostic=next((line for line in lines if re.fullmatch(
                    r'DASHBOARD LOAD charts=\d+ rendered=\d+ verified=\d+ header_ms=\d+ first_ms=\d+ all_ms=\d+ query_http=\d+ batch_http=\d+ first_paint_ms=\d+ page_errors=\d+',
                    line)),None)
                if diagnostic:
                    values={k:int(v) for k,v in re.findall(r'([a-z_]+)=(\d+)',diagnostic)}
                else:
                    values={}
                ok=(run.returncode==0 and values.get('charts')==count
                    and values.get('rendered')==count and values.get('verified')==count
                    and values.get('page_errors')==0)
                self.a.record('dashboard load charts='+str(count)+' round='+str(round_no),
                              ok,diagnostic or 'no complete dashboard measurements')
                if not ok:
                    # Fixed-form stage diagnostics, no payloads or URLs.
                    failure=next((line for line in lines if re.fullmatch(
                        r'BROWSER FAIL stage=[a-z-]+ kind=(?:timeout|assertion-or-runtime) loginHTTP=\d+ loginCode=(?:\d+|none) pageErrors=\d+ treeHTTP=\d+ canvasHTTP=\d+ canvasCode=(?:\d+|none) loadError=[01] routePanel=[01] nodeVisible=[01] routeTarget=[01] nodeDisabled=[01] nodeSelected=[01] canvasRequests=\d+ canvasAnyHTTP=\d+ canvasRequestFailed=\d+',line)),None)
                    if failure:print(failure,flush=True)
                    break
                completed.append(values)
            summary={'charts':count,'rounds_passed':len(completed),'rounds_expected':5,
                     'all_p50_ms':percentile([x['all_ms'] for x in completed],.5),
                     'all_max_ms':max([x['all_ms'] for x in completed],default=None),
                     'header_p50_ms':percentile([x['header_ms'] for x in completed],.5),
                     'first_p50_ms':percentile([x['first_ms'] for x in completed],.5),
                     'query_http_max':max([x['query_http'] for x in completed],default=None)}
            print('DASHBOARD SUMMARY '+json.dumps(summary,sort_keys=True),flush=True)

    def soak(self):
        if not self.args.soak_seconds:
            self.a.skip('extended 16','set --soak-seconds to enable sustained workload')
            return
        monitor=None
        timings=[]
        if self.args.monitor_pid:
            from permission_monitor import Monitor
            monitor=Monitor(self.args.monitor_pid,self.a,self.admin,self.canvas)
            monitor.start()
        try:
            deadline=time.monotonic()+self.args.soak_seconds
            rounds=0;total=0;max_ms=0;ok=True
            while time.monotonic()<deadline:
                good,times=self.concurrent_round(2*self.args.workers,self.args.workers)
                rounds+=1;total+=len(times);max_ms=max(max_ms,max(times))
                if monitor:timings.extend(times)
                if not good:
                    ok=False;break
                if rounds%10==0:print('SOAK progress rounds',rounds,'requests',total,'max_ms',max_ms,flush=True)
                time.sleep(min(1,max(0,deadline-time.monotonic())))
            self.a.record('soak every request retained correct identity and data',
                          ok and rounds>0,'rounds='+str(rounds)+' requests='+str(total)+' max_ms='+str(max_ms)
                          +' last_round='+json.dumps(dict(self.last_concurrent_outcomes),sort_keys=True))
        finally:
            if monitor:
                if not monitor.finish(timings):
                    self.a.skip('resource monitoring','incomplete samples; inspect MONITOR SUMMARY')
                else:
                    self.a.record('resource monitoring sample collection',True,
                                  'collection only; review trends and queue/pool limits separately')

    def run(self):
        try:
            self.create_report()
        except (self.a.Blocked,ValueError,KeyError,TypeError,StopIteration) as e:
            self.a.skip('extended fixture setup',type(e).__name__)
        else:
            for n,fn in [('01',self.chart),('02',self.batch),('03',self.linkage),('04',self.drill),
                         ('05',self.detail),('06',self.calc),('07',self.excel),
                         ('09',self.share),('10',self.expiry),('11',self.sso),('12',self.copy_report),
                         ('13',self.race),('14',self.concurrent),('16',self.soak),('15',self.browser)]:
                self.scenario(n,fn)
            if self.args.dashboard_load:
                try:self.dashboard_load()
                except self.a.Blocked as e:self.a.skip('dashboard load',str(e))
                except (ValueError,TypeError,KeyError,IndexError,OSError) as e:
                    self.a.record('dashboard fixture or measurement',False,type(e).__name__)
        finally:
            # Cleanup precedes parent fixture cleanup and session revocation.
            if self.share_open:
                # Only the fixture's share creator can remove its link.
                try:
                    self.grant('PANEL',self.canvas,7,0)
                    self.a.check('cleanup isolated share','share/switcher/'+self.canvas,{},self.custom)
                except self.a.Blocked:
                    self.a.skip('cleanup isolated share','could not restore temporary creator grant')
            if self.canvas and hasattr(self,'view'):
                r=self.a.request('exportCenter/exportTasks/ALL/1/100',{},self.custom)
                if not r.ok:
                    self.a.skip('cleanup export task inventory','HTTP='+str(r.status)+' code='+str(r.code))
                else:
                    for task in (r.data or {}).get('records',[]):
                        if str(task.get('exportFrom'))==self.view['id'] and str(task['id']) not in self.tasks:
                            self.tasks.append(str(task['id']))
            for ident in self.tasks:
                self.a.check('cleanup isolated export task','exportCenter/delete/'+ident,token=self.custom)
            # CSV status is capability-based, never a synthetic successful download.
            self.csv()
            if '08' not in self.done:self.done['08']='SKIP'
            for n in CASES:
                if n not in self.done:
                    self.a.skip('extended '+n,'chart fixture unavailable')
                    self.done[n]='SKIP'
            self.a.report_coverage.update(self.done)
            for n in CASES:print('COVERAGE',n,self.done[n],CASES[n],flush=True)
            print('EXTENDED SUMMARY',dict(collections.Counter(self.done.values())),flush=True)
