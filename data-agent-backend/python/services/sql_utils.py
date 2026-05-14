"""SQL utility functions shared across nodes.

Provides sql_trim() for cleaning markdown-wrapped SQL,
and helper functions for SQL-related operations.
"""

from __future__ import annotations

import re


def sql_trim(raw_sql: str) -> str:
    """Strip markdown code block markers and clean SQL output.

    Handles patterns like:
    - ```sql SELECT ... ```
    - ``` SELECT ... ```
    - SELECT ... (no markers)

    Also strips leading/trailing whitespace and trailing semicolons.
    """
    if not raw_sql:
        return ""

    # Remove markdown code block markers
    cleaned = re.sub(r"```(?:sql)?\s*(.*?)\s*```", r"\1", raw_sql, flags=re.DOTALL)

    # Strip whitespace
    cleaned = cleaned.strip()

    # Remove trailing semicolon (some LLMs add it)
    if cleaned.endswith(";"):
        cleaned = cleaned[:-1].strip()

    return cleaned


def is_select_only(sql: str) -> bool:
    """Check if SQL is a SELECT statement (read-only)."""
    stripped = sql.strip().upper()
    return stripped.startswith("SELECT") or stripped.startswith("WITH")


def extract_tables_from_sql(sql: str) -> list[str]:
    """Extract table names from SQL (basic regex, not a full parser).

    Matches FROM and JOIN clauses.
    """
    pattern = r"(?:FROM|JOIN)\s+[`\"']?(\w+)[`\"']?"
    matches = re.findall(pattern, sql, re.IGNORECASE)
    # Deduplicate while preserving order
    seen = set()
    result = []
    for table in matches:
        if table.lower() not in seen:
            seen.add(table.lower())
            result.append(table)
    return result
