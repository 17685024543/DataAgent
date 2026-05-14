"""Prompt template loading and rendering with {{variable}} syntax."""

from __future__ import annotations

import logging
import re
from pathlib import Path
from typing import Any

from db.connection import db_session
from db.repositories import UserPromptConfigRepository

logger = logging.getLogger(__name__)

_PROMPTS_DIR = Path(__file__).parent.parent / "prompts"

# Cache loaded templates to avoid repeated file reads
_template_cache: dict[str, str] = {}


def load_prompt(name: str) -> str:
    """Load a prompt template by name (without .txt extension)."""
    if name in _template_cache:
        logger.debug("Prompt template cache hit: %s", name)
        return _template_cache[name]

    path = _PROMPTS_DIR / f"{name}.txt"
    if not path.exists():
        logger.error("Prompt template not found: %s", path)
        raise FileNotFoundError(f"Prompt template not found: {path}")

    logger.info("Loading prompt template: %s", name)
    content = path.read_text(encoding="utf-8")
    _template_cache[name] = content
    logger.debug("Prompt template loaded: %s, length=%d", name, len(content))
    return content


def render_prompt(name: str, variables: dict[str, Any]) -> str:
    """Load and render a prompt template with the given variables.

    Uses {{variable}} syntax for substitution.
    Missing variables are replaced with empty strings.
    """
    template = load_prompt(name)
    return render_template(template, variables)


def render_template(template: str, variables: dict[str, Any]) -> str:
    """Render a template string with {{variable}} substitution.

    Missing variables are replaced with empty strings to prevent errors.
    """
    def replacer(match: re.Match) -> str:
        key = match.group(1).strip()
        value = variables.get(key, "")
        return str(value) if value is not None else ""

    return re.sub(r"\{\{(\w+)\}\}", replacer, template)


def get_optimization_prompts(
    prompt_type: str,
    agent_id: int | None = None,
) -> list[str]:
    """Load enabled UserPromptConfig optimization prompts for the given type and agent."""
    with db_session() as session:
        configs = UserPromptConfigRepository.get_enabled_configs(session, prompt_type, agent_id)
        prompts = [c.system_prompt for c in configs if c.system_prompt]
        logger.debug("Loaded %d optimization prompts for type=%s, agent=%s", len(prompts), prompt_type, agent_id)
        return prompts


def build_optimization_section(
    prompt_type: str,
    agent_id: int | None = None,
    variables: dict[str, Any] | None = None,
) -> str:
    """Build the optimization section content from UserPromptConfig entries."""
    prompts = get_optimization_prompts(prompt_type, agent_id)
    if not prompts:
        return ""

    parts = ["## 优化要求"]
    for prompt_text in prompts:
        rendered = render_template(prompt_text, variables or {})
        if rendered.strip():
            parts.append(f"- {rendered}")
    return "\n".join(parts)
