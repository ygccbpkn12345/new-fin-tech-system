"""用户数据上传与记忆库解压。"""

from __future__ import annotations

import shutil
import zipfile
import os
import tempfile
import sqlite3
from contextlib import closing
from datetime import datetime
from pathlib import Path

from config import get_path_config
from services.runtime_config import validate_symbol_token
from services.symbol_service import get_symbol_data_status, register_stock_name

ALLOWED_EXTENSIONS = {".csv", ".zip", ".json"}
DATA_TYPES = {
    "technical_indicators",
    "news",
    "fundamentals",
    "fundamentals_balance",
    "fundamentals_income",
    "fundamentals_cashflow",
    "result",
    "train_memory_zip",
    "test_memory_zip",
}


class DataUploadError(ValueError):
    pass


def _ensure_parent(path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)


def _atomic_write(path: Path, content: bytes) -> None:
    _ensure_parent(path)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix='.upload_', suffix='.tmp')
    try:
        with os.fdopen(fd, 'wb') as stream:
            stream.write(content)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(name, path)
    finally:
        Path(name).unlink(missing_ok=True)


def _backup_dir(target: Path) -> Path | None:
    if not target.exists():
        return None
    backup = target.with_name(
        f"{target.name}.bak_{datetime.now().strftime('%Y%m%d_%H%M%S')}"
    )
    shutil.move(str(target), str(backup))
    return backup


def _extract_memory_zip(zip_path: Path, target_dir: Path) -> Path | None:
    import uuid
    stage = target_dir.with_name(target_dir.name + '.stage_' + uuid.uuid4().hex)
    backup = None
    try:
        with zipfile.ZipFile(zip_path, 'r') as zf:
            infos = zf.infolist()
            if sum(i.file_size for i in infos) > 200 * 1024 * 1024:
                raise DataUploadError('记忆库解压内容超限')
            for info in infos:
                name = info.filename.replace('\\', '/')
                parts = name.split('/')
                if name.startswith('/') or ':' in name or '..' in parts or ((info.external_attr >> 16) & 0o170000) == 0o120000:
                    raise DataUploadError('记忆库包含不安全路径')
            stage.mkdir(parents=True)
            for info in infos:
                dest = stage.joinpath(*info.filename.replace('\\','/').split('/'))
                if info.is_dir():
                    dest.mkdir(parents=True, exist_ok=True)
                else:
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    with zf.open(info) as src, dest.open('wb') as out:
                        shutil.copyfileobj(src, out)
            expected = ('router_memory','manager_memory','risk_memory','final_memory')
            if not all((stage / n).is_dir() for n in expected):
                raise DataUploadError('记忆库缺少四个集合目录')
            for name in expected:
                database = stage / name / 'chroma.sqlite3'
                if not database.is_file():
                    raise DataUploadError('记忆集合缺少Chroma数据库')
                try:
                    with closing(sqlite3.connect(database.as_uri() + '?mode=ro', uri=True)) as connection:
                        if connection.execute('PRAGMA integrity_check').fetchone()[0] != 'ok':
                            raise DataUploadError('记忆数据库校验失败')
                        tables = {r[0] for r in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
                        if not {'collections','segments','embeddings'} <= tables:
                            raise DataUploadError('记忆库版本或结构不兼容')
                        names = {r[0] for r in connection.execute('SELECT name FROM collections')}
                        if name not in names:
                            raise DataUploadError('记忆库缺少对应集合')
                except sqlite3.DatabaseError as exc:
                    raise DataUploadError('记忆库数据库不可读取') from exc
        if target_dir.exists():
            backup = target_dir.with_name(target_dir.name + '.bak_' + uuid.uuid4().hex)
            target_dir.rename(backup)
        stage.rename(target_dir)
        return backup
    except Exception:
        if backup and backup.exists() and not target_dir.exists():
            backup.rename(target_dir)
        raise
    finally:
        if stage.exists():
            shutil.rmtree(stage)


def save_uploaded_file(
    symbol: str,
    data_type: str,
    filename: str,
    content: bytes,
    data_overrides: dict | None = None,
) -> dict:
    code = validate_symbol_token(symbol)
    if data_type not in DATA_TYPES:
        raise DataUploadError(f"不支持的数据类型: {data_type}")

    suffix = Path(filename).suffix.lower()
    if suffix not in ALLOWED_EXTENSIONS:
        raise DataUploadError("仅支持 csv / zip / json 文件")

    paths = get_path_config(data_overrides)
    data_dir = paths["data_dir"]
    result_dir = paths["result"]
    data_cache = paths["data_cache"]

    saved_path: Path

    if data_type == "technical_indicators":
        saved_path = data_dir / "technical_indicators" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "news":
        saved_path = data_dir / "news" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "result":
        saved_path = result_dir / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "fundamentals":
        saved_path = data_dir / "fundamentals" / "Balance Sheet" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "fundamentals_balance":
        saved_path = data_dir / "fundamentals" / "Balance Sheet" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "fundamentals_income":
        saved_path = data_dir / "fundamentals" / "Income Statement" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type == "fundamentals_cashflow":
        saved_path = data_dir / "fundamentals" / "Cash Flow Statement" / f"{code}.csv"
        _ensure_parent(saved_path)
        _atomic_write(saved_path, content)
    elif data_type in {"train_memory_zip", "test_memory_zip"}:
        if suffix != ".zip":
            raise DataUploadError("记忆库上传必须为 zip 文件")
        mode = "train" if data_type == "train_memory_zip" else "test"
        target_dir = data_cache / code / mode
        import uuid
        tmp_zip = data_cache / code / f".upload_{mode}_{uuid.uuid4().hex}.zip"
        tmp_zip.parent.mkdir(parents=True, exist_ok=True)
        tmp_zip.write_bytes(content)
        try:
            _extract_memory_zip(tmp_zip, target_dir)
        except Exception as exc:
            raise DataUploadError(f"记忆库解压失败: {exc}") from exc
        finally:
            tmp_zip.unlink(missing_ok=True)
        saved_path = target_dir
    else:
        raise DataUploadError(f"未实现的数据类型: {data_type}")

    status = get_symbol_data_status(code, data_overrides)
    return {
        "success": True,
        "symbol": code,
        "dataType": data_type,
        "savedPath": str(saved_path),
        "dataStatus": status,
    }
