from __future__ import annotations

import argparse
import asyncio
import json
import math
import re
import time
from collections import defaultdict
from collections.abc import Sequence
from datetime import datetime
from pathlib import Path
from typing import Any
from uuid import UUID, uuid5

from app.intelligence.candidate_detector import detect_candidate
from app.intelligence.context_grouper import compute_bundle_content_hash, group_messages_in_memory
from app.intelligence.evaluation.schemas import BenchmarkMode, EvalMessageSample, EvaluationReport
from app.intelligence.llm.base import LLMProvider
from app.intelligence.llm.factory import get_llm_provider
from app.intelligence.normalizer import clean_text, ensure_utc, redact_phone_numbers
from app.intelligence.pipeline import extract_and_validate_bundle
from app.intelligence.schemas import BundleMessageView, ContextBundle

EVAL_NAMESPACE = UUID("8b787692-9283-4577-9275-a6462a3d919c")
RAW_PHONE_CHECK_RE = re.compile(r"(?<!\[PHONE_)(?:\+?\d[\d\s().-]{8,16}\d)")


class DatasetGovernanceError(ValueError):
    """Raised when an evaluation dataset violates anonymization or split-leakage rules."""


def _deterministic_uuid(raw_id: str) -> UUID:
    try:
        return UUID(raw_id)
    except ValueError:
        return uuid5(EVAL_NAMESPACE, raw_id)


def load_eval_samples(dataset_path: str | Path) -> list[EvalMessageSample]:
    path = Path(dataset_path)
    raw_content = path.read_text(encoding="utf-8").strip()
    if not raw_content:
        return []
    if path.suffix.lower() == ".jsonl":
        return [
            EvalMessageSample.model_validate_json(line)
            for line in raw_content.splitlines()
            if line.strip()
        ]
    decoded = json.loads(raw_content)
    if not isinstance(decoded, list):
        raise DatasetGovernanceError("JSON dataset must be a list of evaluation samples.")
    return [EvalMessageSample.model_validate(item) for item in decoded]


def validate_dataset_governance(samples: Sequence[EvalMessageSample]) -> None:
    """
    Enforces TDD Section 8.2 governance:
    1) No raw unredacted phone numbers in message text or sender_alias.
    2) Strict dev vs holdout isolation across both (source_group_id, thread_id) and expected_cluster_id.
    """
    thread_splits: dict[tuple[str, str], set[str]] = defaultdict(set)
    cluster_splits: dict[str, set[str]] = defaultdict(set)

    for sample in samples:
        # Check sender alias has no digits matching phone numbers
        sender_digits = re.sub(r"\D", "", sample.sender_alias)
        if len(sender_digits) >= 8:
            raise DatasetGovernanceError(
                f"Sample {sample.message_id} has unredacted numeric sender_alias; use anonymized aliases."
            )

        redacted = redact_phone_numbers(sample.message_text)
        if "[PHONE_REDACTED]" in redacted:
            raise DatasetGovernanceError(
                f"Sample {sample.message_id} contains unredacted phone numbers; anonymize before evaluation."
            )

        thread_splits[(sample.source_group_id, sample.thread_id)].add(sample.split)
        if sample.expected_cluster_id:
            cluster_splits[sample.expected_cluster_id].add(sample.split)

    leaked_threads = [k for k, splits in thread_splits.items() if len(splits) > 1]
    if leaked_threads:
        raise DatasetGovernanceError(
            f"Split leakage detected across (source_group_id, thread_id): {leaked_threads[0]}"
        )
    leaked_clusters = [k for k, splits in cluster_splits.items() if len(splits) > 1]
    if leaked_clusters:
        raise DatasetGovernanceError(
            f"Split leakage detected across expected_cluster_id: {leaked_clusters[0]}"
        )


def _pairwise_co_membership_f1(
    gold_clusters: list[set[str]],
    pred_clusters: list[set[str]],
) -> float:
    def _pairs(clusters: list[set[str]]) -> set[tuple[str, str]]:
        out: set[tuple[str, str]] = set()
        for cl in clusters:
            items = sorted(cl)
            for i in range(len(items)):
                for j in range(i + 1, len(items)):
                    out.add((items[i], items[j]))
        return out

    gold_pairs = _pairs(gold_clusters)
    pred_pairs = _pairs(pred_clusters)
    if not gold_pairs and not pred_pairs:
        return 1.0
    if not gold_pairs or not pred_pairs:
        return 0.0
    tp = len(gold_pairs & pred_pairs)
    prec = tp / len(pred_pairs)
    rec = tp / len(gold_pairs)
    return round((2 * prec * rec / (prec + rec)) if (prec + rec) > 0 else 0.0, 4)


def _normalize_compare(field_name: str, val: Any) -> str:
    if val is None:
        return ""
    if field_name in ("deadline_date", "deadline_at", "deadline_iso"):
        if isinstance(val, datetime):
            return ensure_utc(val).date().isoformat()
        text = str(val).strip()
        return text[:10]
    return re.sub(r"\s+", " ", clean_text(str(val))).lower()


def _extract_predicted_field(validated: Any, field_name: str) -> Any:
    attrs = validated.category_attributes or {}
    if field_name in ("organization", "organizer"):
        return validated.organization
    if field_name in ("location", "location_or_mode"):
        return validated.location
    if field_name in ("url", "application_url", "registration_url"):
        return validated.url
    if field_name in ("deadline_date", "deadline_at", "deadline_iso"):
        return validated.deadline_at
    if field_name == "category":
        return validated.category
    return attrs.get(field_name)


async def _evaluate_subset(
    samples: Sequence[EvalMessageSample],
    mode: BenchmarkMode,
    split_label: str,
    llm_provider: LLMProvider | None,
) -> dict[str, Any]:
    by_source: dict[str, list[EvalMessageSample]] = defaultdict(list)
    for s in samples:
        by_source[s.source_group_id].append(s)

    tp = fp = fn = 0
    latencies_ms: list[float] = []
    total_cost = 0.0
    schema_checks = 0
    schema_passes = 0
    validated_count = 0
    provenance_hits = 0
    provenance_total = 0

    field_matches = 0
    field_totals = 0
    per_field_hits: dict[str, int] = defaultdict(int)
    per_field_counts: dict[str, int] = defaultdict(int)

    grounding_total = 0
    grounding_passed = 0

    gold_clusters_map: dict[str, set[str]] = defaultdict(set)
    pred_clusters: list[set[str]] = []
    seen_pred_cluster_keys: set[tuple[str, ...]] = set()

    gold_canonical_pairs: dict[str, set[str]] = defaultdict(set)
    pred_canonical_pairs: dict[str, set[str]] = defaultdict(set)

    sample_by_uuid: dict[UUID, EvalMessageSample] = {}

    for s in samples:
        uid = _deterministic_uuid(s.message_id)
        sample_by_uuid[uid] = s
        if s.expected_cluster_id:
            gold_clusters_map[s.expected_cluster_id].add(s.message_id)
        if s.expected_canonical_group_id:
            gold_canonical_pairs[s.expected_canonical_group_id].add(s.message_id)

    for src_key, src_samples in by_source.items():
        src_uuid = _deterministic_uuid(f"src:{src_key}")
        user_uuid = _deterministic_uuid("eval-user")
        views = [
            BundleMessageView(
                id=_deterministic_uuid(s.message_id),
                source_id=src_uuid,
                sender_name=s.sender_alias,
                message_text=s.message_text,
                normalized_text=clean_text(s.message_text),
                message_timestamp=ensure_utc(s.timestamp),
                captured_at=ensure_utc(s.timestamp),
            )
            for s in src_samples
        ]
        view_by_id = {v.id: v for v in views}

        # Precompute bundles or isolated single-message bundles by mode
        clusters_by_anchor: dict[str, list[EvalMessageSample]] = defaultdict(list)

        for s in src_samples:
            msg_uuid = _deterministic_uuid(s.message_id)
            t0 = time.perf_counter()
            cand = detect_candidate(s.message_text, ensure_utc(s.timestamp), clean_text(s.message_text))

            if mode in ("rules_only", "rules_plus_context_plus_llm"):
                bundle = group_messages_in_memory(
                    user_id=user_uuid,
                    source_id=src_uuid,
                    trigger_message_id=msg_uuid,
                    window_messages=views,
                )
            else:
                v = view_by_id[msg_uuid]
                bundle = ContextBundle(
                    user_id=user_uuid,
                    source_id=src_uuid,
                    primary_message_id=v.id,
                    supporting_message_ids=[v.id],
                    messages=[v],
                    content_hash=compute_bundle_content_hash([v]),
                )

            # A follow-up fragment grouped with an anchor counts as predicted candidate
            pred_is_cand = cand.is_candidate or (
                mode in ("rules_only", "rules_plus_context_plus_llm") and len(bundle.messages) > 1
            )
            if pred_is_cand and s.is_useful_candidate:
                tp += 1
            elif pred_is_cand and not s.is_useful_candidate:
                fp += 1
            elif not pred_is_cand and s.is_useful_candidate:
                fn += 1

            if pred_is_cand:
                supp_raw_ids = tuple(sorted(sample_by_uuid[mid].message_id for mid in bundle.supporting_message_ids))
                if supp_raw_ids not in seen_pred_cluster_keys:
                    seen_pred_cluster_keys.add(supp_raw_ids)
                    pred_clusters.append(set(supp_raw_ids))

                validated, llm_res = await extract_and_validate_bundle(
                    bundle=bundle,
                    llm_allowed=(mode != "rules_only"),
                    llm_provider=llm_provider if mode != "rules_only" else None,
                    enable_llm=(mode != "rules_only"),
                    reference_now=ensure_utc(s.timestamp),
                )
                if llm_res is not None:
                    schema_checks += 1
                    if llm_res.schema_valid:
                        schema_passes += 1
                    total_cost += llm_res.estimated_cost_usd
                else:
                    schema_checks += 1
                    schema_passes += 1

                if validated.validation_quality in ("VERIFIED", "PARTIAL"):
                    validated_count += 1

                grounding_total += 1
                if not validated.grounding_rejections:
                    grounding_passed += 1

                if s.expected_canonical_group_id:
                    pred_canonical_pairs[validated.canonical_hash].add(s.message_id)

                if s.expected_cluster_id:
                    clusters_by_anchor[s.expected_cluster_id].append(s)

                # Field accuracy check against annotated ground truth
                for f_name, f_expected in s.expected_fields.items():
                    if f_expected is None:
                        continue
                    field_totals += 1
                    per_field_counts[f_name] += 1
                    pred_val = _extract_predicted_field(validated, f_name)
                    if _normalize_compare(f_name, pred_val) == _normalize_compare(f_name, f_expected):
                        field_matches += 1
                        per_field_hits[f_name] += 1

                if s.expected_cluster_id:
                    provenance_total += 1
                    expected_members = gold_clusters_map[s.expected_cluster_id]
                    if expected_members.issubset(set(supp_raw_ids)):
                        provenance_hits += 1

            latencies_ms.append((time.perf_counter() - t0) * 1000.0)

    prec = (tp / (tp + fp)) if (tp + fp) > 0 else 0.0
    rec = (tp / (tp + fn)) if (tp + fn) > 0 else 0.0
    f1 = (2 * prec * rec / (prec + rec)) if (prec + rec) > 0 else 0.0

    grouping_f1 = _pairwise_co_membership_f1(list(gold_clusters_map.values()), pred_clusters)
    dup_acc = _pairwise_co_membership_f1(
        list(gold_canonical_pairs.values()),
        list(pred_canonical_pairs.values()),
    )

    sorted_lat = sorted(latencies_ms)
    p95_idx = min(len(sorted_lat) - 1, max(0, math.ceil(len(sorted_lat) * 0.95) - 1)) if sorted_lat else 0
    p95_ms = round(sorted_lat[p95_idx], 2) if sorted_lat else 0.0

    per_field = {
        k: round(per_field_hits[k] / per_field_counts[k], 4)
        for k in sorted(per_field_counts)
    }

    return {
        "candidate_precision": round(prec, 4),
        "candidate_recall": round(rec, 4),
        "candidate_f1": round(f1, 4),
        "context_grouping_f1": grouping_f1,
        "field_extraction_accuracy": round((field_matches / field_totals) if field_totals > 0 else 0.0, 4),
        "per_field_accuracy": per_field,
        "duplicate_merge_accuracy": dup_acc,
        "provenance_coverage": round((provenance_hits / provenance_total) if provenance_total > 0 else 1.0, 4),
        "schema_compliance_rate": round((schema_passes / schema_checks) if schema_checks > 0 else 1.0, 4),
        "groundedness_rate": round((grounding_passed / grounding_total) if grounding_total > 0 else 1.0, 4),
        "p95_latency_ms": p95_ms,
        "total_llm_cost_usd": round(total_cost, 6),
        "cost_per_validated_result_usd": round((total_cost / validated_count) if validated_count > 0 else 0.0, 6),
        "split": split_label,
    }


async def run_benchmark(
    samples: Sequence[EvalMessageSample],
    mode: BenchmarkMode = "rules_plus_context_plus_llm",
    split: str = "holdout",
    llm_provider: LLMProvider | None = None,
) -> EvaluationReport:
    """
    Runs benchmark evaluation enforcing anonymization/split governance and separating real-world
    messages from synthetic edge-case samples.
    """
    validate_dataset_governance(samples)

    filtered = [s for s in samples if split == "all" or s.split == split]
    real_samples = [s for s in filtered if not s.is_synthetic]
    synth_samples = [s for s in filtered if s.is_synthetic]

    headline_target = real_samples if real_samples else filtered
    metrics = await _evaluate_subset(headline_target, mode=mode, split_label=split, llm_provider=llm_provider)

    synth_summary: dict[str, float] | None = None
    if synth_samples and real_samples:
        synth_metrics = await _evaluate_subset(synth_samples, mode=mode, split_label=split, llm_provider=llm_provider)
        synth_summary = {
            "candidate_f1": synth_metrics["candidate_f1"],
            "field_extraction_accuracy": synth_metrics["field_extraction_accuracy"],
            "context_grouping_f1": synth_metrics["context_grouping_f1"],
        }

    return EvaluationReport(
        mode=mode,
        split=split,
        total_messages=len(filtered),
        real_message_count=len(real_samples),
        synthetic_message_count=len(synth_samples),
        candidate_precision=metrics["candidate_precision"],
        candidate_recall=metrics["candidate_recall"],
        candidate_f1=metrics["candidate_f1"],
        context_grouping_f1=metrics["context_grouping_f1"],
        field_extraction_accuracy=metrics["field_extraction_accuracy"],
        per_field_accuracy=metrics["per_field_accuracy"],
        duplicate_merge_accuracy=metrics["duplicate_merge_accuracy"],
        provenance_coverage=metrics["provenance_coverage"],
        schema_compliance_rate=metrics["schema_compliance_rate"],
        groundedness_rate=metrics["groundedness_rate"],
        p95_latency_ms=metrics["p95_latency_ms"],
        total_llm_cost_usd=metrics["total_llm_cost_usd"],
        cost_per_validated_result_usd=metrics["cost_per_validated_result_usd"],
        synthetic_only_summary=synth_summary,
    )


async def _cli_main() -> None:
    parser = argparse.ArgumentParser(description="Run Extract Intelligence evaluation & ablation benchmarks")
    parser.add_argument("--dataset", required=True, help="Path to anonymized JSON/JSONL evaluation dataset")
    parser.add_argument("--split", default="holdout", choices=["dev", "holdout", "all"])
    parser.add_argument("--compare", action="store_true", help="Compare rules_only vs rules_plus_llm vs rules_plus_context_plus_llm")
    parser.add_argument("--mode", default="rules_plus_context_plus_llm", choices=["rules_only", "rules_plus_llm", "rules_plus_context_plus_llm"])
    args = parser.parse_args()

    samples = load_eval_samples(args.dataset)
    provider = get_llm_provider()
    modes: list[BenchmarkMode] = (
        ["rules_only", "rules_plus_llm", "rules_plus_context_plus_llm"]
        if args.compare
        else [args.mode]
    )
    reports = [
        (await run_benchmark(samples, mode=m, split=args.split, llm_provider=provider)).model_dump()
        for m in modes
    ]
    print(json.dumps(reports, indent=2))


if __name__ == "__main__":
    asyncio.run(_cli_main())
