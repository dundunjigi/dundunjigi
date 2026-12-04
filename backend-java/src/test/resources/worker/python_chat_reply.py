"""Python `chat.reply` 결과를 뽑는다 — Java `ChatReplyParityTest` 가 같은 데이터로 돌린 결과와 비교한다.

데이터는 Java 가 사용자 A · B 에게 똑같이 넣는다. 여기서는 A 의 작업만 정본 코드로 돌리고 커밋한다.
입력: 사례 JSON 배열 파일 경로. 출력: 사례마다 한 줄씩 `PARITY ` + JSON.
"""

from __future__ import annotations

import json
import sys
import uuid
from typing import Any

from sqlalchemy import text

from app.db.session import SessionLocal
from app.infra.queue import ClaimedTask
from app.worker.jobs import chat_reply


class FakeAi:
    def __init__(self, ai: dict[str, Any]) -> None:
        self.ai = ai
        self.calls: list[dict[str, Any]] = []

    def chat(self, payload: dict[str, Any]) -> Any:
        self.calls.append(dict(payload))
        if self.ai.get("error"):
            raise RuntimeError("boom")
        return json.loads(self.ai["response"])


def run(c: dict[str, Any]) -> dict[str, Any]:
    ai = FakeAi(c["ai"])
    task = ClaimedTask(id=uuid.uuid4(), type="chat.reply", payload=c["payload"], attempts=c["attempts"])
    db = SessionLocal()
    if not c["expired"]:
        # 컨테이너가 뜨는 동안 흐른 시간만큼 대화를 앞당긴다 — 메시지 간격(순서)은 그대로다.
        db.execute(
            text(
                "update chat_messages set created_at = created_at + (now() -"
                " (select created_at from chat_messages where id = :reply))"
                " where conversation_id = (select conversation_id from chat_messages where id = :reply)"
            ),
            {"reply": c["payload"]["messageId"]},
        )
        db.commit()
    try:
        result = chat_reply.JOB.run_inline(db, task, ai)
        db.commit()
        outcome: dict[str, Any] = {"result": result}
    except Exception as exc:  # noqa: BLE001 — 어떤 예외든 Java 도 던졌는지만 본다
        db.rollback()
        outcome = {"raised": type(exc).__name__}
    finally:
        db.close()
    return {"id": c["id"], "outcome": outcome, "request": ai.calls[0] if ai.calls else None}


def main(path: str) -> None:
    with open(path, encoding="utf-8") as f:
        cases = json.load(f)
    for c in cases:
        print("PARITY " + json.dumps(run(c)), flush=True)


if __name__ == "__main__":
    main(sys.argv[1])
