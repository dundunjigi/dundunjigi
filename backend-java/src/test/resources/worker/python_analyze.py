"""Python `meal.analyze` 결과를 뽑는다 — Java `AnalyzeMealParityTest` 가 같은 입력으로 돌린 결과와 비교한다.

정본 코드를 그대로 import 한다(복사하지 않는다). 그래서 Python 규칙이 바뀌면 Java 테스트가 바로 깨진다.
입력: 사례 JSON 배열 파일 경로. 출력: 사례마다 한 줄씩 `PARITY ` + JSON.

사례마다 같은 값의 식사 A · B 를 만들고 A 만 여기서 돌린다. B 는 Java 가 돌린다.
AI 응답은 JSON 문자열로 받아 `json.loads` 한다 — 실제 클라이언트(`response.json()`)처럼 실수는 float 다.
"""

from __future__ import annotations

import json
import sys
import uuid
from datetime import UTC, datetime
from decimal import Decimal
from typing import Any

from app.db.session import SessionLocal
from app.infra.ai import AiRequestRejected
from app.infra.queue import ClaimedTask
from app.models.enums import FoodCategory, MealItemSource, MealStatus
from app.tests.factories import make_food_ref, make_meal, make_meal_item, make_user
from app.worker.jobs import analyze_meal


class FakeAi:
    def __init__(self, ai: dict[str, Any]) -> None:
        self.ai = ai
        self.calls: list[dict[str, Any]] = []

    def analyze_meal(self, payload: dict[str, Any]) -> dict[str, Any]:
        self.calls.append(dict(payload))
        error = self.ai.get("error")
        if error == "retryable":
            raise RuntimeError("boom")
        if error == "rejected":
            raise AiRequestRejected(400, "/analyze-meal")
        return json.loads(self.ai["response"])


def _insert_food_refs(cases: list[dict[str, Any]]) -> None:
    db = SessionLocal()
    try:
        for c in cases:
            for ref in c["foodRefs"]:
                category = ref.get("category")
                make_food_ref(
                    db,
                    food_ref_id=ref["id"],
                    name=ref["name"],
                    category=None if category is None else FoodCategory(category),
                )
        db.commit()
    finally:
        db.close()


def _make_meal(db, user_id: uuid.UUID, c: dict[str, Any]):
    m = c["meal"]
    meal = make_meal(db, user_id=user_id, status=MealStatus(m["status"]))
    meal.image_key = m.get("imageKey")
    meal.raw_text = m.get("rawText")
    meal.is_recalculation = bool(m.get("recalculation"))
    if m.get("deleted"):
        meal.deleted_at = datetime.now(UTC)
    db.flush()
    for item in c["existingItems"]:
        amount = Decimal(item["amount"])
        if item["source"] == "MODEL":
            make_meal_item(
                db,
                meal_id=meal.id,
                display_name=item["name"],
                estimated_amount=amount,
                estimated_unit=item["unit"],
                source=MealItemSource.MODEL,
            )
        else:
            make_meal_item(
                db,
                meal_id=meal.id,
                display_name=item["name"],
                estimated_amount=None,
                estimated_unit=None,
                confirmed_amount=amount,
                confirmed_unit=item["unit"],
                confidence=None,
                source=MealItemSource.USER,
            )
    return meal


def _task(meal, attempts: int) -> ClaimedTask:
    """`services/meal.py::create_meal` 이 넣는 payload 그대로 (`test_analyze_meal_job._task`)."""
    return ClaimedTask(
        id=uuid.uuid4(),
        type="meal.analyze",
        payload={
            "mealId": str(meal.id),
            "mealType": meal.meal_type.value,
            "eatenAt": meal.eaten_at.isoformat(),
            "stage": "MAINTENANCE",
            "imageKey": meal.image_key,
            "rawText": meal.raw_text,
        },
        attempts=attempts,
    )


def run(c: dict[str, Any]) -> dict[str, Any]:
    db = SessionLocal()
    try:
        user = make_user(db)
        meal_a = _make_meal(db, user.id, c)
        meal_b = _make_meal(db, user.id, c)
        task = _task(meal_a, c["attempts"])
        meal_a_id, meal_b_id = str(meal_a.id), str(meal_b.id)
        db.commit()
    finally:
        db.close()

    ai = FakeAi(c["ai"])
    db = SessionLocal()
    try:
        result = analyze_meal.JOB.run_inline(db, task, ai)
        db.commit()
        outcome: dict[str, Any] = {"result": result}
    except Exception as exc:  # noqa: BLE001 — 어떤 예외든 Java 도 던졌는지만 본다
        db.rollback()
        outcome = {"raised": type(exc).__name__}
    finally:
        db.close()

    return {
        "id": c["id"],
        "mealA": meal_a_id,
        "mealB": meal_b_id,
        "outcome": outcome,
        "request": ai.calls[0] if ai.calls else None,
    }


def main(path: str) -> None:
    with open(path, encoding="utf-8") as f:
        cases = json.load(f)
    # Java 가 나중에 돌 때와 같은 food_refs 상태에서 이름 매칭하도록 먼저 전부 넣는다
    _insert_food_refs(cases)
    for c in cases:
        print("PARITY " + json.dumps(run(c)), flush=True)


if __name__ == "__main__":
    main(sys.argv[1])
