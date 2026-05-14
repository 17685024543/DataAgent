"""Application settings loaded from YAML config with environment variable overrides."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

import yaml
from pydantic import BaseModel, Field
from pydantic_settings import BaseSettings

_CONFIG_DIR = Path(__file__).parent
_DEFAULT_CONFIG = _CONFIG_DIR / "settings.yaml"


def _load_yaml(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {}
    with open(path, encoding="utf-8") as f:
        return yaml.safe_load(f) or {}


def _deep_merge(base: dict, override: dict) -> dict:
    result = base.copy()
    for key, value in override.items():
        if key in result and isinstance(result[key], dict) and isinstance(value, dict):
            result[key] = _deep_merge(result[key], value)
        else:
            result[key] = value
    return result


def _env_override(cfg: dict, prefix: str = "DATA_AGENT") -> dict:
    """Override config values from environment variables.
    e.g. DATA_AGENT_DATABASE_URL -> cfg["database"]["url"]
    """
    for key, value in os.environ.items():
        if not key.startswith(prefix + "_"):
            continue
        parts = key[len(prefix) + 1 :].lower().split("_", 1)
        if len(parts) == 2:
            section, field = parts
            if section in cfg and isinstance(cfg[section], dict):
                cfg[section][field] = value
            else:
                cfg[section] = {field: value}
        elif len(parts) == 1:
            cfg[parts[0]] = value
    return cfg


class DatabaseSettings(BaseModel):
    url: str = "mysql+pymysql://root:root@127.0.0.1:3306/saa_data_agent?charset=utf8mb4"
    pool_size: int = 10
    max_overflow: int = 20
    pool_recycle: int = 3600


class VectorStoreSettings(BaseModel):
    type: str = "memory"
    persist_path: str = "data/vector_store.pkl"
    elasticsearch_url: str = "http://localhost:9200"
    table_topk_limit: int = 10
    table_similarity_threshold: float = 0.2
    default_topk_limit: int = 8
    default_similarity_threshold: float = 0.4


class CodeExecutorSettings(BaseModel):
    mode: str = "local"
    python_max_tries_count: int = 5
    timeout_seconds: int = 30
    max_memory_mb: int = 512
    docker_image: str = "continuumio/anaconda3:latest"
    docker_remote_url: str | None = None


class LangfuseSettings(BaseModel):
    enabled: bool = False
    otlp_endpoint: str = "http://localhost:4318"


class ServerSettings(BaseModel):
    host: str = "0.0.0.0"
    port: int = 8000
    workers: int = 1


class FileSettings(BaseModel):
    type: str = "local"
    path: str = "uploads"
    url_prefix: str = "/uploads"


class AppSettings(BaseSettings):
    database: DatabaseSettings = Field(default_factory=DatabaseSettings)
    vector_store: VectorStoreSettings = Field(default_factory=VectorStoreSettings)
    code_executor: CodeExecutorSettings = Field(default_factory=CodeExecutorSettings)
    langfuse: LangfuseSettings = Field(default_factory=LangfuseSettings)
    server: ServerSettings = Field(default_factory=ServerSettings)
    file: FileSettings = Field(default_factory=FileSettings)

    max_sql_retry_count: int = 10
    max_plan_repair_attempts: int = 3
    max_table_relation_retries: int = 3
    max_python_retry_count: int = 5
    max_turn_history: int = 5


def load_settings(config_path: str | Path | None = None) -> AppSettings:
    path = Path(config_path) if config_path else _DEFAULT_CONFIG
    raw = _load_yaml(path)
    raw = _env_override(raw)
    return AppSettings(**raw)


settings = load_settings()
