"""OpenTelemetry observability integration with Langfuse support.

Provides tracing via OTLP HTTP exporter, per-thread token accumulation,
span attribute helpers, and W3C Trace Context parsing.
Equivalent to Java LangfuseService + StreamContext observability.
"""

from __future__ import annotations

import logging
from typing import Any

from opentelemetry import trace
from opentelemetry.sdk.resources import Resource
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from opentelemetry.trace import StatusCode

from config.settings import settings

logger = logging.getLogger(__name__)

# Module-level tracer reference
_tracer: trace.Tracer | None = None


# ---------------------------------------------------------------------------
# Initialization
# ---------------------------------------------------------------------------

def init_observability() -> None:
    """Configure OpenTelemetry TracerProvider with OTLP HTTP exporter.

    When Langfuse is enabled, exports spans to the configured OTLP endpoint
    (default ``http://localhost:4318``).  Uses W3C Trace Context propagation.
    """
    global _tracer

    if not settings.langfuse.enabled:
        logger.info("Langfuse observability is disabled")
        return

    try:
        from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter

        resource = Resource.create({"service.name": "data-agent-python"})
        provider = TracerProvider(resource=resource)

        exporter = OTLPSpanExporter(endpoint=f"{settings.langfuse.otlp_endpoint}/v1/traces")
        provider.add_span_processor(BatchSpanProcessor(exporter))

        trace.set_tracer_provider(provider)
        _tracer = trace.get_tracer("data-agent")

        logger.info(
            "Observability initialized: endpoint=%s",
            settings.langfuse.otlp_endpoint,
        )
    except Exception:
        logger.exception("Failed to initialize observability")


def get_tracer() -> trace.Tracer:
    """Return the DataAgent tracer.

    If observability was not initialized, returns a no-op tracer.
    """
    global _tracer
    if _tracer is None:
        _tracer = trace.get_tracer("data-agent")
    return _tracer


# ---------------------------------------------------------------------------
# Per-thread Token Accumulator (Task 11.2)
# ---------------------------------------------------------------------------

class TokenAccumulator:
    """Accumulates token counts per thread and flushes them as span events.

    Mirrors the Java ``TOKEN_ACCUMULATOR`` in LangfuseService.
    """

    def __init__(self) -> None:
        # thread_id -> {"prompt_tokens": int, "completion_tokens": int}
        self._counts: dict[str, dict[str, int]] = {}

    def accumulate(
        self,
        thread_id: str,
        prompt_tokens: int = 0,
        completion_tokens: int = 0,
    ) -> None:
        """Add token counts for a given thread."""
        if thread_id not in self._counts:
            self._counts[thread_id] = {"prompt_tokens": 0, "completion_tokens": 0}
        bucket = self._counts[thread_id]
        bucket["prompt_tokens"] += prompt_tokens
        bucket["completion_tokens"] += completion_tokens

    def flush(self, thread_id: str, span: Any | None = None) -> dict[str, int]:
        """Flush accumulated token counts for *thread_id*.

        If *span* is provided, records a span event with the totals.
        Returns the flushed counts dict (and removes the accumulator entry).
        """
        counts = self._counts.pop(thread_id, {"prompt_tokens": 0, "completion_tokens": 0})
        total = counts["prompt_tokens"] + counts["completion_tokens"]
        if span is not None and total > 0:
            try:
                span.set_attribute("gen_ai.usage.prompt_tokens", counts["prompt_tokens"])
                span.set_attribute("gen_ai.usage.completion_tokens", counts["completion_tokens"])
                span.set_attribute("gen_ai.usage.total_tokens", total)
            except Exception:
                logger.debug("Failed to set token attributes on span", exc_info=True)
        return counts

    def get_counts(self, thread_id: str) -> dict[str, int]:
        """Return current counts without flushing."""
        return self._counts.get(thread_id, {"prompt_tokens": 0, "completion_tokens": 0})


# Global singleton
token_accumulator = TokenAccumulator()


# ---------------------------------------------------------------------------
# Span Attribute Recording (Task 11.3)
# ---------------------------------------------------------------------------

def record_span_attributes(
    span: Any,
    *,
    input_value: str | None = None,
    output_value: str | None = None,
    agent_id: str | None = None,
    thread_id: str | None = None,
    tokens: int | None = None,
    error: Exception | None = None,
    **extra: Any,
) -> None:
    """Set common DataAgent attributes on an OpenTelemetry span.

    Mirrors the Java attribute keys used in LangfuseService:
    ``input.value``, ``output.value``, ``data_agent.agent_id``, etc.
    """
    if span is None:
        return
    try:
        if input_value is not None:
            span.set_attribute("input.value", input_value)
        if output_value is not None:
            span.set_attribute("output.value", output_value)
        if agent_id is not None:
            span.set_attribute("data_agent.agent_id", str(agent_id))
        if thread_id is not None:
            span.set_attribute("data_agent.thread_id", str(thread_id))
        if tokens is not None:
            span.set_attribute("gen_ai.usage.total_tokens", tokens)
        if error is not None:
            span.set_attribute("error.type", type(error).__name__)
            span.set_attribute("error.message", str(error))
            span.set_status(StatusCode.ERROR, f"{type(error).__name__}: {error}")
            span.record_exception(error)
        for key, value in extra.items():
            span.set_attribute(key, value)
    except Exception:
        logger.debug("Failed to record span attributes", exc_info=True)


# ---------------------------------------------------------------------------
# W3C Trace Context Parsing (Task 11.4)
# ---------------------------------------------------------------------------

def extract_trace_context(traceparent_header: str) -> tuple[str, str, str]:
    """Parse a W3C ``traceparent`` header.

    Format: ``{version}-{trace_id}-{span_id}-{trace_flags}``
    Example: ``00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01``

    Returns:
        Tuple of ``(trace_id, span_id, trace_flags)`` as hex strings.

    Raises:
        ValueError: If the header does not have exactly 4 parts.
    """
    parts = traceparent_header.strip().split("-")
    if len(parts) != 4:
        raise ValueError(
            f"Invalid traceparent header: expected 4 dash-separated parts, got {len(parts)}"
        )
    _version, trace_id, span_id, trace_flags = parts
    return trace_id, span_id, trace_flags
