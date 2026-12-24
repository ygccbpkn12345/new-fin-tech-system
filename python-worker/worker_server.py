"""Local execution boundary for the refactored Java API. No backtest dependency."""
from __future__ import annotations
import io
import os
import uuid
import json
import hashlib
import time
from contextvars import ContextVar
import httpx
from pathlib import Path
import pandas as pd
from fastapi import BackgroundTasks, File, Form, HTTPException, UploadFile, Query
import api_server as server
from services.runtime_config import get_runtime_config, validate_symbol_token
from services.data_upload_service import save_uploaded_file, DataUploadError
from services.task_event_stream import sanitize_public_data
from services.market_data_crawler import MarketDataCrawlerService, normalize_fetch_request
from services.tools.http_tool import ToolExecutionError

app = server.app
INSTANCE_ID = str(uuid.uuid4())
LIMIT = 20 * 1024 * 1024
# Replace only the copied worker's upload route with strict validation.
app.router.routes[:] = [r for r in app.router.routes if getattr(r, 'path', '') not in {'/api/data/upload','/api/data/fetch'}]
TURN = ContextVar('java_chat_turn', default='')


@app.get('/api/data/datasets')
def data_datasets(stockCode: str | None = None, dataType: str | None = None,
                  page: int = Query(1, ge=1), size: int = Query(20, ge=1, le=100)):
    from services.data_catalog import catalogue
    return catalogue(stockCode, dataType, page, size)


@app.get('/api/data/datasets/{code}/{data_type}/rows')
def data_rows(code: str, data_type: str, dateFrom: str | None = None,
              dateTo: str | None = None, page: int = Query(1, ge=1),
              size: int = Query(20, ge=1, le=100)):
    from services.data_catalog import preview
    return preview(code, data_type, dateFrom, dateTo, page, size)

def java_call(path: str, payload: dict) -> dict:
    base = os.getenv('JAVA_API_BASE_URL', 'http://127.0.0.1:8080/api/v1').rstrip('/')
    turn = TURN.get() or str(uuid.uuid4())
    token = hashlib.sha256((turn + path + json.dumps(payload, sort_keys=True)).encode()).hexdigest()
    try:
        response = httpx.post(base + path, json=payload, headers={'Idempotency-Key':token}, timeout=125, trust_env=False)
        body = response.json()
        if not response.is_success or body.get('code') != 'OK':
            raise ToolExecutionError(body.get('message') or 'Java业务服务未接受工具操作')
        return body['data']
    except ToolExecutionError:
        raise
    except Exception as exc:
        raise ToolExecutionError('无法确认Java工具操作状态，请先查询任务，不要重复执行') from exc

def java_start_analysis(stock_code, analysis_date, background_tasks=None):
    payload = {'stockCode':stock_code, 'analysisDate':analysis_date}
    if os.getenv('ANALYST_MYSQL_PROPERTIES'):
        payload['dataSource'] = 'mysql'
    return java_call('/analyses', payload)['analysisId']

class JavaCrawlerProxy:
    def fetch(self, arguments):
        request = {'stockCode':arguments['symbol'], 'startDate':arguments.get('start_date'),
            'endDate':arguments.get('end_date'), 'dataSource':arguments.get('data_source','baostock')}
        job = java_call('/data/fetch-jobs', request)
        base = os.getenv('JAVA_API_BASE_URL','http://127.0.0.1:8080/api/v1').rstrip('/')
        deadline = time.monotonic() + 110
        while job['status'] in {'SUBMITTING','RUNNING'} and time.monotonic() < deadline:
            time.sleep(.25)
            try:
                response = httpx.get(base + '/data/fetch-jobs/' + job['jobId'], timeout=5, trust_env=False)
                response.raise_for_status()
                job = response.json()['data']
            except Exception as exc:
                raise ToolExecutionError('抓取已提交，但暂时不能查询结果，请在数据页面查看') from exc
        if job['status'] not in {'SUCCEEDED','PARTIAL'}:
            return {'status':'error','message':job.get('errorMessage') or '抓取尚未确认完成，请查看数据任务'}
        result = job.get('result') or {}
        return {'status':'ok' if job['status']=='SUCCEEDED' else 'partial',
            'message':result.get('message','资料抓取完成'),'symbol':request['stockCode'],
            'count':result.get('marketRowCount',0),'latestDate':result.get('latestDate'),
            'dataStatus':result.get('dataStatus',{}),'jobId':job['jobId']}

# Algorithm aliases reference the same trusted implementation objects.
server._local_tools['stock_prediction']._start_task = java_start_analysis
server._local_tools['market_data_crawler']._crawler = JavaCrawlerProxy()

@app.get('/internal/health')
def internal_health():
    real = os.getenv('BACKEND_USE_REAL_MODEL', '').lower() in {'true','yes','1','on'}
    return {'instanceId': INSTANCE_ID, 'analysisMode': 'model' if real or os.getenv('ANALYST_MYSQL_PROPERTIES') else 'mock'}

@app.get('/internal/tasks/{task_id}')
def internal_task(task_id: str):
    task = server._get_task(task_id)
    if task is None:
        raise HTTPException(404, 'Task no longer exists')
    return {'instanceId': INSTANCE_ID, **sanitize_public_data(task)}

@app.get('/internal/conversations/{conversation_id}')
def internal_conversation(conversation_id: str):
    session = server.chat_orchestrator.store.get(conversation_id)
    if session is None:
        raise HTTPException(404, 'Conversation no longer exists')
    return {'instanceId': INSTANCE_ID, 'conversationId': session.id,
        'pendingTool': session.pending_tool, 'missingParameters': [],
        'awaitingConfirmation': bool(session.pending_confirmation), 'taskId': session.task_id}

class JavaChatRequest(server.ChatRequest):
    javaConversationId: str | None = None

@app.post('/internal/chat/messages')
def internal_chat(request: JavaChatRequest, background_tasks: BackgroundTasks):
    if request.conversationId and server.chat_orchestrator.store.get(request.conversationId) is None:
        raise HTTPException(409, 'CHAT_RUNTIME_LOST')
    marker = TURN.set(f'{request.javaConversationId}/{request.clientMessageId}')
    try:
        return server.send_chat_message(request, background_tasks)
    finally:
        TURN.reset(marker)

@app.post('/api/data/fetch')
def configured_fetch(request: dict):
    try:
        arguments = normalize_fetch_request(request)
    except ValueError:
        raise HTTPException(422,'抓取参数无效')
    # New instance captures configured output paths for this operation.
    return MarketDataCrawlerService().fetch(arguments)

@app.post('/api/data/upload')
async def strict_upload(symbol: str = Form(...), dataType: str = Form(...), file: UploadFile = File(...)):
    try:
        validate_symbol_token(symbol)
        content = await file.read(LIMIT + 1)
        if len(content) > LIMIT:
            raise HTTPException(413, 'UPLOAD_TOO_LARGE')
        if not content:
            raise HTTPException(422, '文件不能为空')
        name = file.filename or 'upload.csv'
        memory = dataType in {'train_memory_zip','test_memory_zip'}
        if Path(name).suffix.lower() != ('.zip' if memory else '.csv'):
            raise HTTPException(415, 'UNSUPPORTED_FILE_TYPE')
        allowed = {'technical_indicators','news','result','fundamentals_balance','fundamentals_income','fundamentals_cashflow','train_memory_zip','test_memory_zip'}
        if dataType not in allowed:
            raise HTTPException(422, '不支持的数据类型')
        if not memory:
            frame = pd.read_csv(io.BytesIO(content), encoding='utf-8-sig')
            cols = set(frame.columns)
            expected = {'news': {'Publish Time','Title'}, 'result': {'date','pct_change'}}
            if dataType == 'technical_indicators':
                valid = 'date' in cols and bool(cols & {'close','current_price','price'})
            elif dataType in expected:
                valid = expected[dataType] <= cols
            else:
                valid = '统计截止日期' in cols
            if not valid or frame.empty:
                raise HTTPException(422, '文件为空或缺少必需列')
            date_col = 'Publish Time' if dataType == 'news' else '统计截止日期' if dataType.startswith('fundamentals_') else 'date'
            parsed = pd.to_datetime(frame[date_col], errors='coerce')
            if parsed.isna().any() or (date_col == 'date' and parsed.duplicated().any()):
                raise HTTPException(422, '日期无效或存在重复交易日期')
        return save_uploaded_file(symbol, dataType, name, content)
    except HTTPException:
        raise
    except (DataUploadError, ValueError, UnicodeError, pd.errors.ParserError) as exc:
        raise HTTPException(422, '上传资料无法解析或结构不完整') from exc
