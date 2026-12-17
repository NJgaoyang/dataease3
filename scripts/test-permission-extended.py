#!/usr/bin/env python3
"""Offline tests for the acceptance harness itself; never log in or modify resources."""
import copy
import io
import json
import runpy
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch
import permission_extended as ext

ROOT=Path(__file__).resolve().parent
base=runpy.run_path(str(ROOT/'verify-permissions.py'),run_name='acceptance_harness_test')


class HarnessTest(unittest.TestCase):
    def test_registry_has_all_16_distinct_scenarios(self):
        self.assertEqual(list(ext.CASES),['%02d'%i for i in range(1,17)])
        self.assertEqual(len(set(ext.CASES.values())),16)

    def test_rows_are_exact_and_not_metadata(self):
        dto={'data':{'tableRow':[{'region':'A'}],'fields':[{'dataeaseName':'region'}],
                     'sourceFields':[{'originName':'rbac_secret'}]}}
        self.assertTrue(ext.safe_rows(dto,'region',['A'],'secret'))
        self.assertFalse(ext.safe_rows(dto,'region',['B'],'secret'))
        self.assertFalse(ext.safe_rows({},'region',[],'secret'))
        self.assertTrue(ext.safe_rows({'data':{'tableRow':[]}},'region',[],'secret'))
        leak=copy.deepcopy(dto);leak['data']['tableRow'][0]['secret']='alpha'
        self.assertFalse(ext.safe_rows(leak,'region',['A'],'secret'))
        leak=copy.deepcopy(dto);leak['data']['tableRow'][0]['other']='beta'
        self.assertFalse(ext.safe_rows(leak,'region',['A'],'secret'))
        leak=copy.deepcopy(dto);leak['data']['fields'].append({'dataeaseName':'secret'})
        self.assertFalse(ext.safe_rows(leak,'region',['A'],'secret'))

    def test_query_body_does_not_mutate_published_chart_or_reuse_data(self):
        view={'id':'1','sceneId':'2','data':{'old':'data'},'chartExtRequest':{'user':'1'}}
        body=ext.query_body(view,user='3')
        self.assertNotIn('data',body)
        self.assertEqual(body['chartExtRequest']['user'],'3')
        self.assertEqual(view['chartExtRequest']['user'],'1')
        self.assertIn('data',view)

    def test_chart_fixture_has_required_axes_and_bounded_rows(self):
        f={'id':'9','name':'region','extField':0}
        view=ext.chart_payload('10',[f],'fixture')
        self.assertEqual(view['tableId'],'10')
        self.assertEqual(view['dataFrom'],'dataset')
        self.assertEqual(view['type'],'table-info')
        self.assertEqual(view['resultCount'],100)
        for axis in ('xAxis','xAxisExt','yAxis','yAxisExt','drillFields','extLabel','extTooltip'):
            self.assertIsInstance(view[axis],list)
        self.assertNotIn('sort',f)

    def test_browser_fixture_has_history_adapter_background(self):
        view=ext.chart_payload('10',[{'id':'9','name':'region'}],'fixture')
        view['id']='100'
        comp=ext.chart_component(view,1)
        self.assertEqual(comp['canvasId'],'canvas-main')
        self.assertEqual(comp['commonBackground']['innerPadding']['mode'],'uniform')
        self.assertEqual(comp['commonBackground']['borderRadius']['topLeft'],0)
        self.assertEqual(comp['y'],15)
        self.assertTrue(view['customStyle']['text']['show'])
        self.assertIn('tableHeader',view['customAttr'])
        self.assertIn('tableCell',view['customAttr'])
        self.assertIn('functionCfg',view['senior'])

    def test_dashboard_fixture_inventory_and_layout(self):
        created=[]
        checked=[]
        class API:
            cleanup=[]
            @staticmethod
            def as_id(value):return value
            @staticmethod
            def record(label,passed,detail=''):
                checked.append(passed)
                return passed
        suite=ext.Suite.__new__(ext.Suite)
        suite.a=API()
        suite.org='1'
        def must(label,path,body=None,token=None):
            created.append((path,body))
            return '100'
        suite.must=must
        views=[ext.chart_payload('10',[{'id':'9','name':'region'}],'fixture_'+str(i))
               for i in range(32)]
        for i,v in enumerate(views):v['id']=str(1000+i)
        suite.open_canvas=lambda ident:{'canvasViewInfo':{v['id']:v for v in views}}
        ident,stored=suite.publish_chart_fixture('fixture',views,grid=True)
        self.assertEqual(ident,'100')
        self.assertEqual(len(stored),32)
        self.assertEqual(suite.a.cleanup,[('PANEL','100','1','dashboard')])
        comps=json.loads(created[0][1]['componentData'])
        self.assertEqual(len({(v['x'],v['y']) for v in comps}),32)
        self.assertEqual(created[1][1]['activeViewIds'],[v['id'] for v in views])
        self.assertEqual(checked,[True])

    def test_monitor_numeric_samples_and_percentiles(self):
        import permission_monitor as mon
        fields="Timestamp EU OU OC MU YGC YGCT FGC FGCT GCT"
        values="5 20 30 40 50 6 0.3 0 0 0.4"
        self.assertEqual(mon.jstat_values(fields+"\n"+values)['OU'],30)
        self.assertEqual(mon.percentile([3,1,2,5],.95),5)
        self.assertEqual(mon.percentile([], .5),None)
        self.assertEqual(mon.numeric_pool(dict(active=1,idle=2,total=3,waiting=0,maximum=5))['waiting'],0)
        with self.assertRaises(ValueError):mon.numeric_pool({'active':1})
        with self.assertRaises(ValueError):mon.jstat_values('bad')

    def test_actual_xlsx_shared_and_inline_cells(self):
        xmlns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'
        out=io.BytesIO()
        with zipfile.ZipFile(out,'w') as z:
            z.writestr('xl/sharedStrings.xml','<sst xmlns="'+xmlns+'"><si><t>region</t></si></sst>')
            z.writestr('xl/worksheets/sheet1.xml','<worksheet xmlns="'+xmlns+'"><sheetData>'
                       '<row><c t="s"><v>0</v></c></row><row><c t="inlineStr"><is><t>A</t></is></c></row>'
                       '</sheetData></worksheet>')
        self.assertEqual(ext.xlsx_rows(out.getvalue()),[['region'],['A']])
        with self.assertRaises(ValueError):ext.xlsx_rows(b'{"code":70001}')

    def test_403_is_not_a_universal_pass(self):
        check=base['check'];g=check.__globals__
        for http,code,empty,expected,passed in [(403,70001,False,'deny',True),
                (403,None,True,'deny',False),(403,None,True,'menu-deny',True),
                (404,70002,False,'deny',False),(500,40001,False,'deny',False),
                (200,0,False,'deny',False),(401,20001,False,'unauth',True)]:
            with patch.dict(g,{'request':lambda *a,**k:base['Response'](http,code,None,1,empty)}):
                check('synthetic classifier','test',expect=expected)
                self.assertEqual(g['results'][-1],passed)

    def test_sso_exchanges_only_a_successful_url_string(self):
        url = 'https://bi.example.com/bi/#/authorization?ticket=fixture'
        for flag, data, accepted in [(True, url, True), (False, url, False), ('true', url, False),
                                     (True, {'url': url}, False), (False, None, False)]:
            with self.subTest(success=flag, data=data), patch('urllib.request.build_opener') as opener:
                http = opener.return_value.open.return_value.__enter__.return_value
                http.status = 200
                http.read.return_value = json.dumps({'success': flag, 'data': data, 'message': ''}).encode()
                response = base['request']('tpa/wechat-mini-app/url', {})
                api = Mock()
                token = base['Response'](200, 0, {'token': 'fixture'}, 1)
                denied = base['Response'](401, 20001, None, 1)
                api.request.side_effect = [token, denied, response, token, denied]
                api.identity.return_value = {'id': '7'}
                api.record.side_effect = lambda label, passed, *args: passed
                suite = ext.Suite.__new__(ext.Suite)
                suite.a, suite.args, suite.org, suite.foreign = api, Mock(sso=True), '1', '2'
                suite.second_actor = lambda: ('role', '7', 'session', '13800138001')
                suite.query = Mock()
                with patch('builtins.input', return_value=''), patch('getpass.getpass', return_value='x' * 32):
                    suite.sso()
                calls = [args[1] for args, _ in api.request.call_args_list
                         if args[0] == 'tpa/wechat-mini-app/exchange']
                # The second exchange checks rejection of ticket re-use.
                self.assertEqual(calls, [{'ticket': 'fixture'}] * (2 if accepted else 0))


if __name__=='__main__':
    unittest.main()
