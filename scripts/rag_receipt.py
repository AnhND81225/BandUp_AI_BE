"""Failure-only pilot telemetry. Never serialize provider bodies or exception messages."""
from collections import Counter
import math

CODES = frozenset("""
AI_FEATURE_DISABLED AI_EMERGENCY_PAUSED AI_INPUT_TOO_LARGE AI_DAILY_QUOTA_EXCEEDED
AI_CONCURRENCY_LIMIT AI_SPEND_LIMIT AI_PROVIDER_RATE_LIMITED AI_PROVIDER_UNAVAILABLE
AI_PROVIDER_REJECTED AI_CALL_OUTCOME_UNKNOWN AI_OUTPUT_INVALID RAG_EVALUATION_FAILED
RAG_CORPUS_CHANGED RAG_INDEX_NOT_READY SERVICE_TEMPORARILY_UNAVAILABLE ACCESS_DENIED
VALIDATION_FAILED UNAUTHORIZED RATE_LIMITED AI_EMBEDDING_INVALID
AI_EMBEDDING_TIMEOUT AI_EMBEDDING_IO_UNKNOWN AI_EMBEDDING_DNS AI_EMBEDDING_CONNECT
AI_EMBEDDING_TLS RAG_EMBEDDING_SERVICE_TIMEOUT INDEX_WAIT_EXPIRED RAG_INGESTION_FAILED AI_VECTOR_INVALID
AI_VECTOR_MODEL_MISMATCH AI_PROVIDER_NOT_CONFIGURED RAG_MODEL_MISMATCH
""".split())


def safe_code(value):
    return value if isinstance(value, str) and value in CODES else "OTHER"


def snapshot(fetch):
    """Read existing administrative counters once. Missing data stays unknown."""
    info = {"ledger": None}
    try:
        totals = fetch("ai/usage/summary")
        keys = ("requests", "successCount", "failedCount", "unknownUsageRequests",
                "unknownCostRequests", "simulatedRequests", "estimatedCostUsd")
        info["ledger"] = {k: totals[k] for k in keys if type(totals.get(k)) in (int, float)
                          and math.isfinite(totals[k]) and totals[k] >= 0}
    except Exception:
        pass
    try:
        rows = fetch("ai/usage/calls")
        info["callStates"] = dict(Counter(
            r["status"] if r.get("status") in ("COMPLETED", "STARTED") else safe_code(r.get("status"))
            for r in rows))
    except Exception:
        pass
    return info
