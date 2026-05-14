"""Data access layer for querying DataAgent database tables."""

from __future__ import annotations

from typing import Sequence

from sqlalchemy import and_
from sqlalchemy.orm import Session

from db.models import (
    Agent,
    AgentDatasource,
    AgentDatasourceTables,
    AgentKnowledge,
    BusinessKnowledge,
    ChatMessage,
    ChatSession,
    Datasource,
    LogicalRelation,
    ModelConfig,
    SemanticModel,
    UserPromptConfig,
)


class ModelConfigRepository:
    @staticmethod
    def get_active_chat_config(session: Session) -> ModelConfig | None:
        return (
            session.query(ModelConfig)
            .filter(
                and_(
                    ModelConfig.model_type == "CHAT",
                    ModelConfig.is_active == True,  # noqa: E712
                    ModelConfig.is_deleted == 0,
                )
            )
            .first()
        )

    @staticmethod
    def get_active_embedding_config(session: Session) -> ModelConfig | None:
        return (
            session.query(ModelConfig)
            .filter(
                and_(
                    ModelConfig.model_type == "EMBEDDING",
                    ModelConfig.is_active == True,  # noqa: E712
                    ModelConfig.is_deleted == 0,
                )
            )
            .first()
        )

    @staticmethod
    def get_by_id(session: Session, config_id: int) -> ModelConfig | None:
        return session.query(ModelConfig).filter(ModelConfig.id == config_id).first()


class AgentRepository:
    @staticmethod
    def get_by_id(session: Session, agent_id: int) -> Agent | None:
        return session.query(Agent).filter(Agent.id == agent_id).first()

    @staticmethod
    def get_published_agents(session: Session) -> Sequence[Agent]:
        return session.query(Agent).filter(Agent.status == "published").all()

    @staticmethod
    def search_agents(session: Session, keyword: str | None = None, status: str | None = None) -> Sequence[Agent]:
        query = session.query(Agent)
        if status:
            query = query.filter(Agent.status == status)
        if keyword:
            query = query.filter(Agent.name.ilike(f"%{keyword}%"))
        return query.all()


class DatasourceRepository:
    @staticmethod
    def get_by_id(session: Session, datasource_id: int) -> Datasource | None:
        return session.query(Datasource).filter(Datasource.id == datasource_id).first()


class AgentDatasourceRepository:
    @staticmethod
    def get_active_datasource_id(session: Session, agent_id: int) -> int | None:
        result = (
            session.query(AgentDatasource.datasource_id)
            .filter(
                and_(
                    AgentDatasource.agent_id == agent_id,
                    AgentDatasource.is_active == 1,
                )
            )
            .first()
        )
        return result[0] if result else None

    @staticmethod
    def get_agent_datasource_config(session: Session, agent_id: int) -> Datasource | None:
        ad = (
            session.query(AgentDatasource)
            .filter(
                and_(
                    AgentDatasource.agent_id == agent_id,
                    AgentDatasource.is_active == 1,
                )
            )
            .first()
        )
        if not ad:
            return None
        return session.query(Datasource).filter(Datasource.id == ad.datasource_id).first()

    @staticmethod
    def get_select_tables(session: Session, agent_id: int) -> list[str]:
        result = (
            session.query(AgentDatasourceTables.table_name)
            .join(AgentDatasource, AgentDatasourceTables.agent_datasource_id == AgentDatasource.id)
            .filter(
                and_(
                    AgentDatasource.agent_id == agent_id,
                    AgentDatasource.is_active == 1,
                )
            )
            .all()
        )
        return [r[0] for r in result]


class AgentKnowledgeRepository:
    @staticmethod
    def get_active_knowledge_ids(session: Session, agent_id: int, knowledge_type: str) -> list[int]:
        query = session.query(AgentKnowledge.id).filter(
            and_(
                AgentKnowledge.agent_id == agent_id,
                AgentKnowledge.is_recall == 1,
                AgentKnowledge.is_deleted == 0,
            )
        )
        if knowledge_type:
            query = query.filter(AgentKnowledge.type == knowledge_type)
        return [r[0] for r in query.all()]

    @staticmethod
    def get_by_id(session: Session, knowledge_id: int) -> AgentKnowledge | None:
        return session.query(AgentKnowledge).filter(AgentKnowledge.id == knowledge_id).first()

    @staticmethod
    def get_soft_deleted(session: Session, limit: int = 100) -> Sequence[AgentKnowledge]:
        return (
            session.query(AgentKnowledge)
            .filter(
                and_(
                    AgentKnowledge.is_deleted == 1,
                    AgentKnowledge.is_resource_cleaned == 0,
                )
            )
            .limit(limit)
            .all()
        )


class BusinessKnowledgeRepository:
    @staticmethod
    def get_active_knowledge_ids(session: Session, agent_id: int) -> list[int]:
        return [
            r[0]
            for r in (
                session.query(BusinessKnowledge.id)
                .filter(
                    and_(
                        BusinessKnowledge.agent_id == agent_id,
                        BusinessKnowledge.is_recall == 1,
                        BusinessKnowledge.is_deleted == 0,
                    )
                )
                .all()
            )
        ]

    @staticmethod
    def get_by_id(session: Session, knowledge_id: int) -> BusinessKnowledge | None:
        return session.query(BusinessKnowledge).filter(BusinessKnowledge.id == knowledge_id).first()

    @staticmethod
    def get_by_agent_id(session: Session, agent_id: int) -> Sequence[BusinessKnowledge]:
        return (
            session.query(BusinessKnowledge)
            .filter(
                and_(
                    BusinessKnowledge.agent_id == agent_id,
                    BusinessKnowledge.is_deleted == 0,
                )
            )
            .all()
        )


class LogicalRelationRepository:
    @staticmethod
    def get_by_datasource_id(session: Session, datasource_id: int) -> Sequence[LogicalRelation]:
        return (
            session.query(LogicalRelation)
            .filter(
                and_(
                    LogicalRelation.datasource_id == datasource_id,
                    LogicalRelation.is_deleted == 0,
                )
            )
            .all()
        )

    @staticmethod
    def get_by_tables(
        session: Session, datasource_id: int, table_names: list[str]
    ) -> Sequence[LogicalRelation]:
        return (
            session.query(LogicalRelation)
            .filter(
                and_(
                    LogicalRelation.datasource_id == datasource_id,
                    LogicalRelation.is_deleted == 0,
                    LogicalRelation.source_table_name.in_(table_names),
                )
            )
            .all()
        )


class SemanticModelRepository:
    @staticmethod
    def get_by_agent_and_tables(
        session: Session, agent_id: int, datasource_id: int, table_names: list[str]
    ) -> Sequence[SemanticModel]:
        return (
            session.query(SemanticModel)
            .filter(
                and_(
                    SemanticModel.agent_id == agent_id,
                    SemanticModel.datasource_id == datasource_id,
                    SemanticModel.status == 1,
                    SemanticModel.table_name.in_(table_names),
                )
            )
            .all()
        )


class UserPromptConfigRepository:
    @staticmethod
    def get_enabled_configs(
        session: Session, prompt_type: str, agent_id: int | None = None
    ) -> Sequence[UserPromptConfig]:
        query = session.query(UserPromptConfig).filter(
            and_(
                UserPromptConfig.prompt_type == prompt_type,
                UserPromptConfig.enabled == True,  # noqa: E712
            )
        )
        if agent_id is not None:
            query = query.filter(
                (UserPromptConfig.agent_id == agent_id) | (UserPromptConfig.agent_id.is_(None))
            )
        else:
            query = query.filter(UserPromptConfig.agent_id.is_(None))
        return query.order_by(UserPromptConfig.priority.desc()).all()


class ChatSessionRepository:
    @staticmethod
    def get_by_id(session: Session, session_id: str) -> ChatSession | None:
        return session.query(ChatSession).filter(ChatSession.id == session_id).first()


class ChatMessageRepository:
    @staticmethod
    def get_recent_messages(session: Session, session_id: str, limit: int = 10) -> Sequence[ChatMessage]:
        return (
            session.query(ChatMessage)
            .filter(ChatMessage.session_id == session_id)
            .order_by(ChatMessage.create_time.desc())
            .limit(limit)
            .all()
        )

    @staticmethod
    def get_first_message(session: Session, session_id: str) -> ChatMessage | None:
        return (
            session.query(ChatMessage)
            .filter(ChatMessage.session_id == session_id)
            .order_by(ChatMessage.create_time.asc())
            .first()
        )
