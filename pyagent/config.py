"""环境变量配置（.env / 进程环境）。

所有配置项均可通过环境变量覆盖；`.env` 文件只在环境变量缺失时生效。
与 Java 版共享 MySQL schema 与 Redis 键空间，配置命名尽量沿用 Java 侧。
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from urllib.parse import quote, urlparse

ALLOWED_PROVIDERS = ("mock", "dashscope", "ollama", "agnes", "newland")
DEFAULT_STRICT_PROVIDER = "newland"
DEFAULT_TIMEOUT_SECONDS = 180
TIMEOUT_MIN_SECONDS = 30
TIMEOUT_MAX_SECONDS = 600
MAX_ITERATIONS_MIN = 1
MAX_ITERATIONS_MAX = 16
MAX_ITERATIONS_DEFAULT = 8


def _load_env_file(path: Path) -> None:
    if not path.exists():
        return
    try:
        content = path.read_text(encoding="utf-8")
    except OSError:
        return
    for raw in content.splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if not key:
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            value = value[1:-1]
        os.environ.setdefault(key, value)


def _env(name: str, default: str) -> str:
    value = os.environ.get(name)
    return default if value is None or value == "" else value


def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        return int(raw.strip())
    except ValueError:
        return default


def _env_bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _env_float(name: str, default: float) -> float:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    try:
        return float(raw.strip())
    except ValueError:
        return default


def parse_mysql_url(raw: str) -> tuple[str, int, str]:
    """解析 `mysql://` 或 Java 风格 `jdbc:mysql://host:port/db?params`。"""
    value = (raw or "").strip()
    if value.startswith("jdbc:"):
        value = value[len("jdbc:") :]
    if value.startswith("mysql://"):
        value = "http://" + value[len("mysql://") :]
    if "://" not in value:
        value = "http://" + value
    parsed = urlparse(value)
    host = parsed.hostname or "127.0.0.1"
    port = parsed.port or 3306
    database = (parsed.path or "").lstrip("/") or "rdmpdb"
    return host, int(port), database


@dataclass(frozen=True)
class ProviderConfig:
    name: str
    base_url: str = ""
    api_key: str = ""
    auth_token: str = ""
    model: str = ""
    anthropic_version: str = "2023-06-01"
    connect_timeout_ms: int = 3000
    read_timeout_ms: int = 60000
    retry_max_tokens: int = 0
    retry_budget_ms: int = 90000

    @property
    def strict_output(self) -> bool:
        return self.name == DEFAULT_STRICT_PROVIDER


@dataclass(frozen=True)
class Settings:
    env: str = "local"
    profiles: str = "local"
    gateway_port: int = 9080
    internal_port: int = 9081

    db_url: str = "mysql://127.0.0.1:3306/rdmpdb"
    db_user: str = "root"
    db_password: str = ""
    rdmp_base_url: str = "http://127.0.0.1:9081/api/rdmp"

    redis_url: str = "redis://127.0.0.1:6379/0"
    redis_key_prefix: str = "nxch:agent"
    conversation_store: str = "redis"
    conversation_retention_days: int = 7
    conversation_max_sessions: int = 50
    conversation_max_turns: int = 50
    conversation_snippet_length: int = 60

    session_store: str = "memory"
    session_ttl_minutes: int = 120
    session_keep_last: int = 20

    model_provider: str = "mock"
    model_max_tokens: int = 4096

    dashscope_base_url: str = "https://dashscope.aliyuncs.com/compatible-mode/v1"
    dashscope_api_key: str = ""
    dashscope_model: str = "qwen-plus"
    dashscope_connect_timeout_ms: int = 3000
    dashscope_read_timeout_ms: int = 60000

    ollama_base_url: str = "http://127.0.0.1:11434"
    ollama_model: str = "qwen2.5"
    ollama_connect_timeout_ms: int = 3000
    ollama_read_timeout_ms: int = 60000

    agnes_base_url: str = ""
    agnes_api_key: str = ""
    agnes_model: str = "agnes-3.0-flash"
    agnes_anthropic_version: str = "2023-06-01"
    agnes_connect_timeout_ms: int = 3000
    agnes_read_timeout_ms: int = 60000

    newland_base_url: str = ""
    newland_auth_token: str = ""
    newland_model: str = "newland-coding"
    newland_anthropic_version: str = "2023-06-01"
    newland_connect_timeout_ms: int = 10000
    newland_read_timeout_ms: int = 3000000
    newland_retry_max_tokens: int = 16384
    newland_retry_budget_ms: int = 90000

    guard_default_class: str = "L1"
    guard_max_payload_bytes: int = 32768

    dialogue_timeout_seconds: int = DEFAULT_TIMEOUT_SECONDS
    dialogue_history_rounds: int = 10
    dialogue_max_iterations: int = MAX_ITERATIONS_DEFAULT

    decomposition_enabled: bool = True
    decomposition_max_items: int = 10
    decomposition_timeout_ms: int = 60000
    decomposition_max_tokens: int = 4096

    delegate_enabled: bool = True
    delegate_base_url: str = "http://127.0.0.1:9081/api/runtime"
    submit_after_persist: str = "submit-review"
    graph_checkpoint_type: str = "sqlite"
    graph_checkpoint_dir: str = "./data/graph-checkpoints"
    a2a_task_store_dir: str = "./data/a2a-tasks"

    rate_limit_capacity: int = 10
    rate_limit_refill_per_second: float = 5.0
    rate_limit_log_max_per_second: int = 20

    startup_report_enabled: bool = True

    # ---- 派生属性 ----
    @property
    def db_parts(self) -> tuple[str, int, str]:
        return parse_mysql_url(self.db_url)

    @property
    def sqlalchemy_url(self) -> str:
        host, port, database = self.db_parts
        user = quote(self.db_user or "", safe="")
        password = quote(self.db_password or "", safe="")
        return f"mysql+pymysql://{user}:{password}@{host}:{port}/{database}?charset=utf8mb4"

    @property
    def clamped_dialogue_timeout(self) -> int:
        value = self.dialogue_timeout_seconds
        if value < TIMEOUT_MIN_SECONDS:
            return TIMEOUT_MIN_SECONDS
        if value > TIMEOUT_MAX_SECONDS:
            return TIMEOUT_MAX_SECONDS
        return value

    @property
    def normalized_submit_after_persist(self) -> str:
        raw = (self.submit_after_persist or "").strip().lower().replace("_", "-")
        if raw in ("", "submit-review", "auto"):
            return "submit-review"
        if raw in ("none", "false", "off"):
            return "none"
        return "submit-review"

    def provider_config(self) -> ProviderConfig:
        name = (self.model_provider or "mock").strip().lower()
        if name not in ALLOWED_PROVIDERS:
            raise ValueError(f"不支持的模型通道: {name}（允许 {', '.join(ALLOWED_PROVIDERS)}）")
        if name == "mock":
            return ProviderConfig(name="mock", model="mock", read_timeout_ms=self.dashscope_read_timeout_ms)
        if name == "dashscope":
            return ProviderConfig(
                name="dashscope",
                base_url=self.dashscope_base_url,
                api_key=self.dashscope_api_key,
                model=self.dashscope_model,
                connect_timeout_ms=self.dashscope_connect_timeout_ms,
                read_timeout_ms=self.dashscope_read_timeout_ms,
            )
        if name == "ollama":
            return ProviderConfig(
                name="ollama",
                base_url=self.ollama_base_url,
                model=self.ollama_model,
                connect_timeout_ms=self.ollama_connect_timeout_ms,
                read_timeout_ms=self.ollama_read_timeout_ms,
            )
        if name == "agnes":
            return ProviderConfig(
                name="agnes",
                base_url=self.agnes_base_url,
                api_key=self.agnes_api_key,
                model=self.agnes_model,
                anthropic_version=self.agnes_anthropic_version,
                connect_timeout_ms=self.agnes_connect_timeout_ms,
                read_timeout_ms=self.agnes_read_timeout_ms,
            )
        return ProviderConfig(
            name="newland",
            base_url=self.newland_base_url,
            auth_token=self.newland_auth_token,
            model=self.newland_model,
            anthropic_version=self.newland_anthropic_version,
            connect_timeout_ms=self.newland_connect_timeout_ms,
            read_timeout_ms=self.newland_read_timeout_ms,
            retry_max_tokens=self.newland_retry_max_tokens,
            retry_budget_ms=self.newland_retry_budget_ms,
        )

    @classmethod
    def from_env(cls, env_file: str | os.PathLike[str] | None = ".env") -> "Settings":
        if env_file:
            _load_env_file(Path(env_file))
        timeout = _env_int("AGENT_DIALOGUE_TIMEOUT_SECONDS", DEFAULT_TIMEOUT_SECONDS)
        timeout = max(TIMEOUT_MIN_SECONDS, min(TIMEOUT_MAX_SECONDS, timeout))
        provider = _env("MODEL_PROVIDER", "mock").strip().lower()
        if provider not in ALLOWED_PROVIDERS:
            provider = "mock"
        session_store = _env("AGENT_SESSION_STORE", "memory").strip().lower()
        if session_store not in ("memory", "redis"):
            session_store = "memory"
        conversation_store = _env("AGENT_CONVERSATION_STORE", "redis").strip().lower()
        if conversation_store not in ("memory", "redis"):
            conversation_store = "redis"
        redis_url = os.environ.get("REDIS_URL", "").strip()
        if not redis_url:
            redis_host = _env("REDIS_HOST", "127.0.0.1")
            redis_port = _env_int("REDIS_PORT", 6379)
            redis_password = os.environ.get("REDIS_PASSWORD", "")
            if redis_password:
                redis_url = f"redis://:{quote(redis_password, safe='')}@{redis_host}:{redis_port}/0"
            else:
                redis_url = f"redis://{redis_host}:{redis_port}/0"
        return cls(
            env=_env("PYAGENT_ENV", "local"),
            profiles=_env("PYAGENT_PROFILES", "local"),
            gateway_port=_env_int("PYAGENT_PORT_GATEWAY", 9080),
            internal_port=_env_int("PYAGENT_PORT_INTERNAL", 9081),
            db_url=_env("RDMP_DB_URL", "mysql://127.0.0.1:3306/rdmpdb"),
            db_user=_env("RDMP_DB_USER", "root"),
            db_password=_env("RDMP_DB_PASSWORD", ""),
            rdmp_base_url=_env("RDMP_BASE_URL", "http://127.0.0.1:9081/api/rdmp"),
            redis_url=redis_url,
            redis_key_prefix=_env("AGENT_REDIS_KEY_PREFIX", "nxch:agent"),
            conversation_store=conversation_store,
            conversation_retention_days=_env_int("AGENT_CONVERSATION_RETENTION_DAYS", 7),
            conversation_max_sessions=_env_int("AGENT_CONVERSATION_MAX_SESSIONS", 50),
            conversation_max_turns=_env_int("AGENT_CONVERSATION_MAX_TURNS", 50),
            conversation_snippet_length=_env_int("AGENT_CONVERSATION_SNIPPET_LENGTH", 60),
            session_store=session_store,
            session_ttl_minutes=_env_int("AGENT_SESSION_TTL_MINUTES", 120),
            session_keep_last=_env_int("AGENT_SESSION_KEEP_LAST", 20),
            model_provider=provider,
            model_max_tokens=_env_int("AGENT_MODEL_MAX_TOKENS", 4096),
            dashscope_base_url=_env("DASHSCOPE_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            dashscope_api_key=_env("DASHSCOPE_API_KEY", ""),
            dashscope_model=_env("DASHSCOPE_MODEL", "qwen-plus"),
            dashscope_connect_timeout_ms=_env_int("DASHSCOPE_CONNECT_TIMEOUT_MS", 3000),
            dashscope_read_timeout_ms=_env_int("DASHSCOPE_READ_TIMEOUT_MS", 60000),
            ollama_base_url=_env("OLLAMA_BASE_URL", "http://127.0.0.1:11434"),
            ollama_model=_env("OLLAMA_MODEL", "qwen2.5"),
            ollama_connect_timeout_ms=_env_int("OLLAMA_CONNECT_TIMEOUT_MS", 3000),
            ollama_read_timeout_ms=_env_int("OLLAMA_READ_TIMEOUT_MS", 60000),
            agnes_base_url=_env("AGNES_BASE_URL", ""),
            agnes_api_key=_env("AGNES_API_KEY", ""),
            agnes_model=_env("AGNES_MODEL", "agnes-3.0-flash"),
            agnes_anthropic_version=_env("AGNES_ANTHROPIC_VERSION", "2023-06-01"),
            agnes_connect_timeout_ms=_env_int("AGNES_CONNECT_TIMEOUT_MS", 3000),
            agnes_read_timeout_ms=_env_int("AGNES_READ_TIMEOUT_MS", 60000),
            newland_base_url=_env("NEWLAND_BASE_URL", ""),
            newland_auth_token=_env("NEWLAND_AUTH_TOKEN", ""),
            newland_model=_env("NEWLAND_MODEL", "newland-coding"),
            newland_anthropic_version=_env("NEWLAND_ANTHROPIC_VERSION", "2023-06-01"),
            newland_connect_timeout_ms=_env_int("NEWLAND_CONNECT_TIMEOUT_MS", 10000),
            newland_read_timeout_ms=_env_int("NEWLAND_READ_TIMEOUT_MS", 3000000),
            newland_retry_max_tokens=_env_int("NEWLAND_RETRY_MAX_TOKENS", 16384),
            newland_retry_budget_ms=_env_int("NEWLAND_RETRY_BUDGET_MS", 90000),
            guard_default_class=_env("AGENT_GUARD_DEFAULT_CLASS", "L1"),
            guard_max_payload_bytes=_env_int("AGENT_GUARD_MAX_PAYLOAD_BYTES", 32768),
            dialogue_timeout_seconds=timeout,
            dialogue_history_rounds=_env_int("AGENT_DIALOGUE_HISTORY_ROUNDS", 10),
            dialogue_max_iterations=_env_int("AGENT_DIALOGUE_MAX_ITERATIONS", MAX_ITERATIONS_DEFAULT),
            decomposition_enabled=_env_bool("DECOMPOSITION_ENABLED", True),
            decomposition_max_items=_env_int("DECOMPOSITION_MAX_ITEMS", 10),
            decomposition_timeout_ms=_env_int("DECOMPOSITION_TIMEOUT_MS", 60000),
            decomposition_max_tokens=_env_int("DECOMPOSITION_MAX_TOKENS", 4096),
            delegate_enabled=_env_bool("AGENT_DELEGATE_ENABLED", True),
            delegate_base_url=_env("AGENT_DELEGATE_BASE_URL", "http://127.0.0.1:9081/api/runtime"),
            submit_after_persist=_env("AGENT_SUBMIT_AFTER_PERSIST", "submit-review"),
            graph_checkpoint_type=_env("GRAPH_CHECKPOINT_TYPE", "sqlite").strip().lower(),
            graph_checkpoint_dir=_env("GRAPH_CHECKPOINT_DIR", "./data/graph-checkpoints"),
            a2a_task_store_dir=_env("A2A_TASK_STORE_DIR", "./data/a2a-tasks"),
            rate_limit_capacity=_env_int("GATEWAY_RATE_LIMIT_CAPACITY", 10),
            rate_limit_refill_per_second=_env_float("GATEWAY_RATE_LIMIT_REFILL_PER_SECOND", 5.0),
            rate_limit_log_max_per_second=_env_int("GATEWAY_RATE_LIMIT_LOG_MAX_PER_SECOND", 20),
            startup_report_enabled=_env_bool("AGENT_STARTUP_REPORT_ENABLED", True),
        )


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings.from_env()
