"""BeanOutputConverter equivalent — generates JSON schema format instructions for structured output."""

from __future__ import annotations

import json
import logging
from typing import Any, Type

from pydantic import BaseModel

logger = logging.getLogger(__name__)


def get_format_instruction(model_class: Type[BaseModel]) -> str:
    """Generate a JSON format instruction string from a Pydantic model class.

    This is equivalent to Java's BeanOutputConverter.getFormat() which generates
    a JSON schema instruction for the LLM to follow.
    """
    schema = model_class.model_json_schema()
    return (
        "Please respond with a valid JSON object that matches the following schema:\n"
        f"{json.dumps(schema, indent=2, ensure_ascii=False)}"
    )


def extract_json_from_response(text: str) -> dict[str, Any] | None:
    """Extract JSON from LLM response, handling various formats.

    Handles:
    - Pure JSON strings
    - JSON wrapped in ```json ... ``` markdown blocks
    - JSON embedded in text with surrounding content
    """
    text = text.strip()

    # Try direct parse first
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        pass

    # Try extracting from markdown code block
    import re

    patterns = [
        r"```json\s*\n?(.*?)\n?\s*```",
        r"```\s*\n?(.*?)\n?\s*```",
        r"\{[^{}]*(?:\{[^{}]*\}[^{}]*)*\}",
    ]

    for pattern in patterns:
        match = re.search(pattern, text, re.DOTALL)
        if match:
            candidate = match.group(1) if "```" in pattern else match.group(0)
            try:
                return json.loads(candidate)
            except json.JSONDecodeError:
                continue

    logger.warning("Failed to extract JSON from response, text_length=%d, preview=%s", len(text), text[:200] if text else "")
    return None


def parse_structured_output(text: str, model_class: Type[BaseModel]) -> BaseModel | None:
    """Parse LLM response text into a Pydantic model instance."""
    data = extract_json_from_response(text)
    if data is None:
        logger.warning("parse_structured_output: no JSON extracted for model %s", model_class.__name__)
        return None
    try:
        return model_class.model_validate(data)
    except Exception as e:
        logger.warning("parse_structured_output: validation failed for model %s: %s", model_class.__name__, e)
        return None
