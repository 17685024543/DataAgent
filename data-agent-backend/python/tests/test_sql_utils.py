"""Tests for SQL utility functions."""

from __future__ import annotations

from services.sql_utils import sql_trim, is_select_only, extract_tables_from_sql


class TestSqlTrim:
    """Tests for sql_trim()."""

    def test_markdown_sql_block(self):
        """Strip ```sql ... ``` markers."""
        raw = "```sql\nSELECT * FROM users\n```"
        assert sql_trim(raw) == "SELECT * FROM users"

    def test_markdown_plain_block(self):
        """Strip ``` ... ``` markers (no language tag)."""
        raw = "```\nSELECT id FROM orders\n```"
        assert sql_trim(raw) == "SELECT id FROM orders"

    def test_plain_sql_no_markers(self):
        """Plain SQL without markers is returned as-is (trimmed)."""
        raw = "  SELECT name FROM products  "
        assert sql_trim(raw) == "SELECT name FROM products"

    def test_trailing_semicolon_removed(self):
        """Trailing semicolons are stripped."""
        raw = "SELECT 1;"
        assert sql_trim(raw) == "SELECT 1"

    def test_trailing_semicolon_with_whitespace(self):
        """Trailing semicolons with whitespace are fully stripped."""
        raw = "SELECT 1;  "
        assert sql_trim(raw) == "SELECT 1"

    def test_empty_string(self):
        """Empty input returns empty string."""
        assert sql_trim("") == ""

    def test_none_input(self):
        """None input returns empty string."""
        assert sql_trim(None) == ""

    def test_whitespace_only(self):
        """Whitespace-only input returns empty string."""
        assert sql_trim("   ") == ""

    def test_multiline_sql_in_block(self):
        """Multi-line SQL inside markdown block is preserved."""
        raw = "```sql\nSELECT\n  a,\n  b\nFROM t\n```"
        assert sql_trim(raw) == "SELECT\n  a,\n  b\nFROM t"


class TestIsSelectOnly:
    """Tests for is_select_only()."""

    def test_select_statement(self):
        """Plain SELECT is recognized as read-only."""
        assert is_select_only("SELECT * FROM users") is True

    def test_select_with_leading_whitespace(self):
        """Leading whitespace does not affect detection."""
        assert is_select_only("   SELECT 1") is True

    def test_with_cte(self):
        """WITH (CTE) is recognized as read-only."""
        assert is_select_only("WITH cte AS (SELECT 1) SELECT * FROM cte") is True

    def test_insert_statement(self):
        """INSERT is not read-only."""
        assert is_select_only("INSERT INTO users (name) VALUES ('a')") is False

    def test_update_statement(self):
        """UPDATE is not read-only."""
        assert is_select_only("UPDATE users SET name = 'b'") is False

    def test_delete_statement(self):
        """DELETE is not read-only."""
        assert is_select_only("DELETE FROM users WHERE id = 1") is False

    def test_case_insensitive(self):
        """Lowercase 'select' is still detected."""
        assert is_select_only("select * from t") is True

    def test_empty_string(self):
        """Empty string is not a SELECT."""
        assert is_select_only("") is False


class TestExtractTablesFromSql:
    """Tests for extract_tables_from_sql()."""

    def test_from_clause(self):
        """Tables in FROM clause are extracted."""
        tables = extract_tables_from_sql("SELECT * FROM users")
        assert tables == ["users"]

    def test_join_clause(self):
        """Tables in JOIN clause are extracted."""
        sql = "SELECT * FROM orders JOIN users ON orders.user_id = users.id"
        tables = extract_tables_from_sql(sql)
        assert "orders" in tables
        assert "users" in tables

    def test_multiple_joins(self):
        """Multiple JOINs are all captured."""
        sql = "SELECT * FROM a LEFT JOIN b ON a.id = b.a_id INNER JOIN c ON b.id = c.b_id"
        tables = extract_tables_from_sql(sql)
        assert tables == ["a", "b", "c"]

    def test_deduplication(self):
        """Duplicate table references are removed."""
        sql = "SELECT * FROM users u1 JOIN users u2 ON u1.id = u2.id"
        tables = extract_tables_from_sql(sql)
        assert tables == ["users"]

    def test_backtick_quoted_table(self):
        """Backtick-quoted table names are handled."""
        tables = extract_tables_from_sql("SELECT * FROM `my_table`")
        assert tables == ["my_table"]

    def test_double_quoted_table(self):
        """Double-quoted table names are handled."""
        tables = extract_tables_from_sql('SELECT * FROM "my_table"')
        assert tables == ["my_table"]

    def test_empty_sql(self):
        """Empty SQL returns empty list."""
        assert extract_tables_from_sql("") == []

    def test_no_tables(self):
        """SQL without FROM/JOIN returns empty list."""
        assert extract_tables_from_sql("SELECT 1") == []

    def test_subquery_from(self):
        """FROM in subquery extracts the table name."""
        sql = "SELECT * FROM (SELECT id FROM products) sub"
        tables = extract_tables_from_sql(sql)
        assert "products" in tables
