"""MySQL 连接（SQLAlchemy 2.0 + PyMySQL，与 Java 版共用 rdmpdb）。"""

from __future__ import annotations

from contextlib import contextmanager
from typing import Iterator

from sqlalchemy import create_engine
from sqlalchemy.engine import Engine
from sqlalchemy.orm import Session, sessionmaker

from pyagent.config import Settings, get_settings

_engine: Engine | None = None
_engine_url: str | None = None
_session_factory: sessionmaker | None = None


def _build_url(settings: Settings) -> str:
    url = settings.sqlalchemy_url
    if "connect_timeout" not in url:
        url = url + ("&connect_timeout=3" if "?" in url else "?connect_timeout=3")
    return url


def get_engine(settings: Settings | None = None) -> Engine:
    global _engine, _engine_url, _session_factory
    current = settings or get_settings()
    url = _build_url(current)
    if _engine is None or _engine_url != url:
        _engine = create_engine(url, pool_pre_ping=True, pool_recycle=1800, future=True)
        _session_factory = sessionmaker(bind=_engine, autoflush=False, expire_on_commit=False, future=True)
        _engine_url = url
    return _engine


def get_session_factory(settings: Settings | None = None) -> sessionmaker:
    get_engine(settings)
    assert _session_factory is not None
    return _session_factory


@contextmanager
def session_scope(settings: Settings | None = None) -> Iterator[Session]:
    factory = get_session_factory(settings)
    session = factory()
    try:
        yield session
        session.commit()
    except Exception:
        session.rollback()
        raise
    finally:
        session.close()


def dispose_engine() -> None:
    global _engine, _engine_url, _session_factory
    if _engine is not None:
        try:
            _engine.dispose()
        except Exception:
            pass
    _engine = None
    _engine_url = None
    _session_factory = None


def ping_db(settings: Settings | None = None) -> bool:
    try:
        with get_engine(settings).connect() as conn:
            conn.exec_driver_sql("SELECT 1")
        return True
    except Exception:
        return False
