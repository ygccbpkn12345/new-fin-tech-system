"""Exercise all 32 public operations against running local services.

Uses demonstration analysis and copies the existing news sample back unchanged.
Never calls an external data provider or configures a model credential.
"""
import argparse
import json
import re
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from jsonschema import Draft202012Validator, FormatChecker

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--base', default='http://127.0.0.1:8080/api/v1')
args = parser.parse_args()
spec = json.loads((root/'docs/api/analyst-refactor-openapi-v1.json').read_text(encoding='utf-8'))
covered = set()
checks = 0

def check(method, path, body=None, expected=200, headers=None, raw=None):
    global checks
    encoded = raw if raw is not None else json.dumps(body).encode() if body is not None else None
    h = {'Content-Type':'application/json', **(headers or {})}
    request = urllib.request.Request(args.base+path, data=encoded, headers=h, method=method)
    try:
        response = urllib.request.urlopen(request, timeout=30)
    except urllib.error.HTTPError as error:
        response = error
    assert response.code == expected, (method,path,response.code,response.read().decode(errors='replace'))
    clean = path.split('?')[0]
    for template, operations in spec['paths'].items():
        if re.fullmatch(re.sub(r'\{[^}]+\}',r'[^/]+',template), clean) and method.lower() in operations:
            op = operations[method.lower()]
            break
    else:
        raise AssertionError('Route not in contract: '+path)
    covered.add(op['operationId'])
    checks += 1
    payload = response.read()
    if expected == 204:
        assert not payload
        return None
    if 'text/event-stream' in response.headers.get('Content-Type',''):
        events=[]
        for line in payload.decode().splitlines():
            if line.startswith('data:'):
                event=json.loads(line[5:].strip())
                Draft202012Validator({'$ref':'#/components/schemas/AnalysisEvent','components':spec['components']},format_checker=FormatChecker()).validate(event)
                events.append(event)
        assert any(e['eventType']=='completed' for e in events), 'Missing terminal event'
        return events
    data=json.loads(payload)
    definition=op['responses'][str(expected)]
    if '$ref' in definition:
        definition=spec['components']['responses'][definition['$ref'].split('/')[-1]]
    schema=definition['content']['application/json']['schema']
    Draft202012Validator({**schema,'components':spec['components']},format_checker=FormatChecker()).validate(data)
    assert 'requestId' in data
    return data.get('data')

check('GET','/health')
stocks=check('GET','/stocks?size=100')
code=next(s['stockCode'] for s in stocks['items'] if s['available'])
check('GET',f'/stocks/{code}/data-status')
dates=check('GET',f'/stocks/{code}/available-dates')['dates']
date='2025-11-28' if '2025-11-28' in dates else dates[0]
settings=check('GET','/settings')
check('PATCH','/settings',{'llmConfig':{'timeout':settings['llmConfig']['timeout']}})

news=(root/'python-worker/data/news'/f'{code}.csv').read_bytes()
boundary='AnalystSmoke'+uuid.uuid4().hex
multipart=(f'--{boundary}\r\nContent-Disposition: form-data; name="stockCode"\r\n\r\n{code}\r\n'
 f'--{boundary}\r\nContent-Disposition: form-data; name="dataType"\r\n\r\nnews\r\n'
 f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{code}.csv"\r\nContent-Type: text/csv\r\n\r\n').encode()+news+f'\r\n--{boundary}--\r\n'.encode()
check('POST','/data/uploads',expected=201,raw=multipart,headers={'Content-Type':f'multipart/form-data; boundary={boundary}','Idempotency-Key':uuid.uuid4().hex})
# Invalid range exercises fetch admission without downloading or replacing prices.
check('POST','/data/fetch-jobs',{'stockCode':code,'startDate':'2025-11-28','endDate':'2025-11-01'},422,{'Idempotency-Key':uuid.uuid4().hex})
check('GET','/data/fetch-jobs/'+str(uuid.uuid4()),expected=404)
catalog=check('GET',f'/data/datasets?stockCode={code}&size=100')
assert catalog['total'] > 0
dataset=catalog['items'][0]
preview=check('GET',f'/data/datasets/{code}/{dataset["dataType"]}/rows?size=2')
assert preview['columns'] and len(preview['items']) <= 2
check('GET',f'/data/fetch-jobs?stockCode={code}')

request={'stockCode':code,'analysisDate':date,'dataSource':'local_file'}
token=uuid.uuid4().hex
task=check('POST','/analyses',request,202,{'Idempotency-Key':token})
again=check('POST','/analyses',request,202,{'Idempotency-Key':token})
assert task['analysisId']==again['analysisId']
aid=task['analysisId']
deadline=time.monotonic()+35
while time.monotonic()<deadline:
    task=check('GET','/analyses/'+aid)
    if task['status'] in {'COMPLETED','FAILED','UNKNOWN','INTERRUPTED'}:
        break
    time.sleep(.4)
assert task['status']=='COMPLETED',task
report=check('GET',f'/analyses/{aid}/result')
assert report['analysisMode']=='mock', 'Smoke run requires demonstration mode'
check('GET','/analyses?size=20')
check('GET',f'/analyses/{aid}/events')
reflection=check('GET',f'/analyses/{aid}/reflection')
while reflection['status'] in {'PENDING','RUNNING'} and time.monotonic()<deadline:
    time.sleep(.3);reflection=check('GET',f'/analyses/{aid}/reflection')

conversation=check('POST','/conversations',{'title':'联调验证'},201)
cid=conversation['conversationId']
check('GET','/conversations')
check('GET','/conversations/'+cid)
check('PATCH','/conversations/'+cid,{'title':'联调验证：参数补全'})
message={'clientMessageId':uuid.uuid4().hex,'message':'帮我分析中兴通讯'}
turn=check('POST',f'/conversations/{cid}/messages',message)
repeat=check('POST',f'/conversations/{cid}/messages',message)
assert repeat['replayed'] is True
check('GET',f'/conversations/{cid}/messages')
check('DELETE','/conversations/'+cid,expected=204)

check('GET','/algorithms')
local=check('GET','/algorithms/local-tools')['items'][0]
name='smoke_'+uuid.uuid4().hex[:12]
definition={'name':name,'description':'协议联调临时登记','requiredParameters':local['requiredParameters'],'kind':'python','localTool':local['name'],'http':None}
check('POST','/algorithms',definition,201)
check('GET','/algorithms/'+name)
check('PUT','/algorithms/'+name,{**definition,'description':'协议联调更新登记'})
check('DELETE','/algorithms/'+name,expected=204)
check('DELETE','/analyses/'+aid,expected=204)
assert len(covered)==32,(len(covered),covered)
result={'httpChecks':checks,'operationsCovered':len(covered),'analysisMode':report['analysisMode'],'analysisId':aid,
 'positiveFetchNotExecuted':True,'message':'All response schemas passed; fetch failure paths only; no external data or real-model call.'}
(root/'.runtime/smoke-result.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps(result,ensure_ascii=True,indent=2))
