import io
import zipfile
from fastapi.testclient import TestClient
from worker_server import app

client = TestClient(app)

def test_worker_identity_and_mode_are_explicit():
    result = client.get('/internal/health')
    assert result.status_code == 200
    assert result.json()['instanceId']
    assert result.json()['analysisMode'] in {'mock', 'model'}

def test_missing_session_is_not_silently_recreated():
    assert client.get('/internal/conversations/not-existing').status_code == 404

def test_csv_missing_required_columns_is_rejected():
    response = client.post('/api/data/upload', data={'symbol':'000063','dataType':'news'},
        files={'file':('bad.csv', b'wrong,column\n1,2\n', 'text/csv')})
    assert response.status_code == 422

def test_archive_traversal_is_rejected(tmp_path):
    from services.data_upload_service import _extract_memory_zip, DataUploadError
    import pytest
    stream=io.BytesIO()
    with zipfile.ZipFile(stream,'w') as z:
        z.writestr('../escape.txt','bad')
    path=tmp_path/'bad.zip'
    path.write_bytes(stream.getvalue())
    with pytest.raises(DataUploadError):
        _extract_memory_zip(path,tmp_path/'memory')

def test_clear_key_disables_environment_fallback(tmp_path, monkeypatch):
    from services import runtime_config
    monkeypatch.setattr(runtime_config, 'RUNTIME_CONFIG_PATH',tmp_path/'settings.json')
    monkeypatch.setenv('DEEPSEEK_API_KEY','test-environment-value')
    assert runtime_config.get_runtime_config()['apiKeyConfigured'] is True
    runtime_config.update_runtime_config({'clearApiKey':True})
    assert runtime_config.get_runtime_config()['apiKeyConfigured'] is False

def test_cleared_key_cannot_reenter_actual_model_arguments(tmp_path, monkeypatch):
    from services import runtime_config
    from config import get_config, get_chat_openai_kwargs
    monkeypatch.setattr(runtime_config,'RUNTIME_CONFIG_PATH',tmp_path/'settings.json')
    monkeypatch.setenv('DEEPSEEK_API_KEY','environment-only-dummy')
    runtime_config.update_runtime_config({'clearApiKey':True})
    assert not get_config().get('api_key')
    assert not get_chat_openai_kwargs().get('api_key')

def test_empty_collection_directories_do_not_replace_real_memory(tmp_path):
    from services.data_upload_service import _extract_memory_zip,DataUploadError
    import pytest
    old=tmp_path/'memory';old.mkdir();(old/'keep.txt').write_text('keep')
    archive=tmp_path/'empty.zip'
    with zipfile.ZipFile(archive,'w') as z:
        for name in ['router_memory','manager_memory','risk_memory','final_memory']:
            z.writestr(name+'/', '')
    with pytest.raises(DataUploadError):_extract_memory_zip(archive,old)
    assert (old/'keep.txt').read_text()=='keep'

def test_builtin_chat_tools_use_java_admission_even_with_alias(tmp_path,monkeypatch):
    import worker_server
    import api_server
    calls=[]
    def admission(path,payload):
        calls.append((path,payload))
        return {'analysisId':'11111111-1111-4111-8111-111111111111'}
    monkeypatch.setattr(worker_server,'java_call',admission,raising=False)
    tool=api_server._local_tools['stock_prediction']
    old_validate=tool._validate
    monkeypatch.setattr(tool,'_validate',lambda *a:'000063')
    try:tool.execute({'stockCode':'000063','analysisDate':'2025-11-28'},None)
    except Exception:pass
    assert calls and calls[0][0]=='/analyses'

def test_tushare_uses_runtime_token_without_request_secret(tmp_path,monkeypatch):
    from services import runtime_config
    from services.market_data_crawler import MarketDataCrawlerService
    import pandas as pd
    monkeypatch.setattr(runtime_config,'RUNTIME_CONFIG_PATH',tmp_path/'settings.json')
    monkeypatch.setenv('TUSHARE_TOKEN','configured-test-token')
    seen=[]
    def loader(symbol,start,end,source,token):
        seen.append(token)
        return pd.DataFrame({'date':['2025-11-27','2025-11-28'],'open':[10.,11.],'close':[10.,11.],'high':[11.,12.],'low':[9.,10.],'volume':[100.,120.]})
    service=MarketDataCrawlerService(frame_loader=loader,data_dir=tmp_path/'data',result_dir=tmp_path/'result',status_provider=lambda _: {})
    service.fetch({'symbol':'000063','start_date':'2025-11-27','end_date':'2025-11-28','data_source':'tushare'})
    assert seen==['configured-test-token']
