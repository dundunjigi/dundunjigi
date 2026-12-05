"""BE 가 소유한 기준값 파일(`backend-java/contract/be-rules.json`) 읽기.

ai 는 BE 코드를 import 하지 않는다. 파일이 없거나 항목 · 값의 모양이 다르면 예외를 낸다 — skip 하지 않는다.
"""

from __future__ import annotations

import json
from decimal import Decimal
from pathlib import Path

RULES_PATH = Path(__file__).resolve().parents[2] / "backend-java" / "contract" / "be-rules.json"


def load(path: Path = RULES_PATH) -> dict:
    rules = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(rules, dict):
        raise ValueError("기준값 파일의 최상위가 객체가 아니다")
    return rules


def value(rules: dict, *keys: str) -> object:
    found: object = rules
    for key in keys:
        if not isinstance(found, dict) or key not in found:
            raise LookupError(f"기준값 {'.'.join(keys)} 가 없다")
        found = found[key]
    return found


def text(rules: dict, *keys: str) -> str:
    found = value(rules, *keys)
    if not isinstance(found, str) or not found:
        raise ValueError(f"기준값 {'.'.join(keys)} 가 비어 있지 않은 문자열이 아니다")
    return found


def integer(rules: dict, *keys: str) -> int:
    found = value(rules, *keys)
    if type(found) is not int:
        raise ValueError(f"기준값 {'.'.join(keys)} 가 정수가 아니다")
    return found


def decimal(rules: dict, *keys: str) -> Decimal:
    """소수는 문자열로만 받는다 — JSON 숫자는 float 를 거치며 근사된다."""
    return Decimal(text(rules, *keys))


def texts(rules: dict, *keys: str) -> frozenset[str]:
    found = value(rules, *keys)
    if not isinstance(found, list) or not found or not all(isinstance(v, str) for v in found):
        raise ValueError(f"기준값 {'.'.join(keys)} 가 문자열 목록이 아니다")
    return frozenset(found)


def stage_values(rules: dict, name: str) -> dict[str, Decimal]:
    """단계 → 그 단계의 `name` 값. 단계가 하나도 없으면 실패한다."""
    stages = value(rules, "stages")
    if not isinstance(stages, dict) or not stages:
        raise ValueError("기준값 stages 가 비어 있지 않은 객체가 아니다")
    return {stage: decimal(rules, "stages", stage, name) for stage in stages}
