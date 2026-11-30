"""Python 채점기 출력을 뽑는다 — Java `PythonParityTest` 가 같은 입력으로 계산한 값과 비교한다.

정본 코드를 그대로 import 한다(복사하지 않는다). 그래서 Python 규칙이 바뀌면 Java 테스트가 바로 깨진다.
입력: 사례 JSON 배열 파일 경로. 출력: 사례마다 한 줄씩 `PARITY ` + JSON (docker 로그가 긴 줄을 자르지 않게).
Decimal 은 문자열로 주고받는다 — float 를 거치면 비교가 무의미하다.
"""

from __future__ import annotations

import json
import sys
from decimal import Decimal

from app.models.enums import MedicationStage
from app.services.evaluation import _rounded_ratio, _shown_target, _state
from app.services.evaluation.rule_engine import evaluate, intake_ratio_pct, meal_targets
from app.services.evaluation.stage_profile import emphasis_for, profile_for


def _d(value: str | None) -> Decimal | None:
    return None if value is None else Decimal(value)


def _s(value: Decimal | None) -> str | None:
    return None if value is None else str(value)


def _e(value) -> str | None:
    return None if value is None else value.value


def run(case: dict) -> dict:
    stage = MedicationStage(case["stage"])
    profile = profile_for(stage)
    kcal, baseline = _d(case["mealKcal"]), _d(case["baselineMealKcal"])
    protein, fiber, sodium = _d(case["proteinG"]), _d(case["fiberG"]), _d(case["sodiumMg"])
    weight = _d(case["weightKg"])

    scores = evaluate(
        profile=profile,
        satiety_after_pct=case["satietyAfterPct"],
        meal_kcal=kcal,
        baseline_meal_kcal=baseline,
        protein_g=protein,
        fiber_g=fiber,
        sodium_mg=sodium,
        weight_kg=weight,
    )
    ratio = intake_ratio_pct(kcal, baseline)
    targets = meal_targets(profile.daily, weight)
    shown = {k: _shown_target(getattr(targets, k)) for k in ("protein_g", "fiber_g", "sodium_mg")}
    return {
        "id": case["id"],
        "quantity": scores.quantity,
        "quality": scores.quality,
        "satiety": scores.satiety,
        "ratio": _s(ratio),
        "roundedRatio": _s(_rounded_ratio(ratio)),
        "targetProteinG": _s(targets.protein_g),
        "targetFiberG": _s(targets.fiber_g),
        "targetSodiumMg": _s(targets.sodium_mg),
        "shownProteinG": _s(shown["protein_g"]),
        "shownFiberG": _s(shown["fiber_g"]),
        "shownSodiumMg": _s(shown["sodium_mg"]),
        "stateProtein": _e(_state(protein, shown["protein_g"], is_limit=False)),
        "stateFiber": _e(_state(fiber, shown["fiber_g"], is_limit=False)),
        "stateSodium": _e(_state(sodium, shown["sodium_mg"], is_limit=True)),
        "emphasis": [axis.value for axis in emphasis_for(stage)],
    }


def main(path: str) -> None:
    with open(path, encoding="utf-8") as f:
        cases = json.load(f)
    for case in cases:
        sys.stdout.write("PARITY " + json.dumps(run(case), ensure_ascii=False) + "\n")
    sys.stdout.flush()


if __name__ == "__main__":
    main(sys.argv[1])
