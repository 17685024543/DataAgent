"""SQLAlchemy ORM models for read-only access to the DataAgent database.

These models map to existing MySQL tables managed by the Java backend.
They are used for querying only -- no migrations or DDL.
"""

from __future__ import annotations

from datetime import datetime

from sqlalchemy import BigInteger, Boolean, Column, DateTime, Double, Integer, String, Text
from sqlalchemy.orm import DeclarativeBase


class Base(DeclarativeBase):
    pass


class Agent(Base):
    __tablename__ = "agent"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    name = Column(String(255))
    description = Column(Text)
    avatar = Column(String(512))
    status = Column(String(50))
    api_key = Column(String(255))
    api_key_enabled = Column(Integer, default=0)
    prompt = Column(Text)
    category = Column(String(100))
    admin_id = Column(BigInteger)
    tags = Column(String(512))
    create_time = Column(DateTime)
    update_time = Column(DateTime)


class ModelConfig(Base):
    __tablename__ = "model_config"

    id = Column(Integer, primary_key=True, autoincrement=True)
    provider = Column(String(100))
    base_url = Column(String(512))
    api_key = Column(String(512))
    model_name = Column(String(255))
    temperature = Column(Double)
    is_active = Column(Boolean, default=False)
    max_tokens = Column(Integer)
    model_type = Column(String(50))
    completions_path = Column(String(255))
    embeddings_path = Column(String(255))
    created_time = Column(DateTime)
    updated_time = Column(DateTime)
    is_deleted = Column(Integer, default=0)
    proxy_enabled = Column(Boolean, default=False)
    proxy_host = Column(String(255))
    proxy_port = Column(Integer)
    proxy_username = Column(String(255))
    proxy_password = Column(String(255))


class Datasource(Base):
    __tablename__ = "datasource"

    id = Column(Integer, primary_key=True, autoincrement=True)
    name = Column(String(255))
    type = Column(String(50))
    host = Column(String(255))
    port = Column(Integer)
    database_name = Column(String(255))
    username = Column(String(255))
    password = Column(String(255))
    connection_url = Column(String(1024))
    status = Column(String(50))
    test_status = Column(String(50))
    description = Column(Text)
    creator_id = Column(BigInteger)
    create_time = Column(DateTime)
    update_time = Column(DateTime)


class AgentDatasource(Base):
    __tablename__ = "agent_datasource"

    id = Column(Integer, primary_key=True, autoincrement=True)
    agent_id = Column(BigInteger)
    datasource_id = Column(Integer)
    is_active = Column(Integer, default=0)
    create_time = Column(DateTime)
    update_time = Column(DateTime)


class AgentKnowledge(Base):
    __tablename__ = "agent_knowledge"

    id = Column(Integer, primary_key=True, autoincrement=True)
    agent_id = Column(Integer)
    title = Column(String(255))
    type = Column(String(50))
    question = Column(Text)
    content = Column(Text)
    is_recall = Column(Integer, default=1)
    embedding_status = Column(String(50))
    error_msg = Column(Text)
    source_filename = Column(String(255))
    file_path = Column(String(512))
    file_size = Column(BigInteger)
    file_type = Column(String(50))
    splitter_type = Column(String(50))
    created_time = Column(DateTime)
    updated_time = Column(DateTime)
    is_deleted = Column(Integer, default=0)
    is_resource_cleaned = Column(Integer, default=0)


class BusinessKnowledge(Base):
    __tablename__ = "business_knowledge"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    business_term = Column(String(255))
    description = Column(Text)
    synonyms = Column(String(1024))
    is_recall = Column(Integer, default=1)
    agent_id = Column(BigInteger)
    created_time = Column(DateTime)
    updated_time = Column(DateTime)
    embedding_status = Column(String(50))
    error_msg = Column(Text)
    is_deleted = Column(Integer, default=0)


class LogicalRelation(Base):
    __tablename__ = "logical_relation"

    id = Column(Integer, primary_key=True, autoincrement=True)
    datasource_id = Column(Integer)
    source_table_name = Column(String(255))
    source_column_name = Column(String(255))
    target_table_name = Column(String(255))
    target_column_name = Column(String(255))
    relation_type = Column(String(50))
    description = Column(Text)
    is_deleted = Column(Integer, default=0)
    created_time = Column(DateTime)
    updated_time = Column(DateTime)


class SemanticModel(Base):
    __tablename__ = "semantic_model"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    agent_id = Column(BigInteger)
    datasource_id = Column(Integer)
    table_name = Column(String(255))
    column_name = Column(String(255))
    business_name = Column(String(255))
    synonyms = Column(String(1024))
    business_description = Column(Text)
    column_comment = Column(Text)
    data_type = Column(String(100))
    status = Column(Integer, default=1)
    created_time = Column(DateTime)
    update_time = Column(DateTime)

    @property
    def prompt_info(self) -> str:
        """Formatted prompt info string, matching Java SemanticModel.getPromptInfo()."""
        return (
            f"业务名称: {self.business_name or ''}, "
            f"表名: {self.table_name or ''}, "
            f"数据库字段名: {self.column_name or ''}, "
            f"字段同义词: {self.synonyms or ''}, "
            f"业务描述: {self.business_description or ''}, "
            f"数据类型: {self.data_type or ''}"
        )


class ChatSession(Base):
    __tablename__ = "chat_session"

    id = Column(String(64), primary_key=True)
    agent_id = Column(Integer)
    title = Column(String(255))
    status = Column(String(50))
    is_pinned = Column(Boolean, default=False)
    user_id = Column(BigInteger)
    create_time = Column(DateTime)
    update_time = Column(DateTime)


class ChatMessage(Base):
    __tablename__ = "chat_message"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    session_id = Column(String(64))
    role = Column(String(50))
    content = Column(Text)
    message_type = Column(String(50))
    message_metadata = Column("metadata", Text)
    create_time = Column(DateTime)


class UserPromptConfig(Base):
    __tablename__ = "user_prompt_config"

    id = Column(String(64), primary_key=True)
    name = Column(String(255))
    prompt_type = Column(String(100))
    agent_id = Column(BigInteger)
    system_prompt = Column(Text)
    enabled = Column(Boolean, default=True)
    description = Column(Text)
    priority = Column(Integer, default=0)
    display_order = Column(Integer, default=0)
    create_time = Column(DateTime)
    update_time = Column(DateTime)
    creator = Column(String(255))


class AgentPresetQuestion(Base):
    __tablename__ = "agent_preset_question"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    agent_id = Column(BigInteger)
    question = Column(Text)
    sort_order = Column(Integer)
    is_active = Column(Boolean, default=False)
    create_time = Column(DateTime)
    update_time = Column(DateTime)


class AgentDatasourceTables(Base):
    __tablename__ = "agent_datasource_tables"

    id = Column(BigInteger, primary_key=True, autoincrement=True)
    agent_datasource_id = Column(Integer)
    table_name = Column(String(255))
