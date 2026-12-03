"""편집 규칙 대조 — Java MealEditingParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON {"amounts": [{"g": 문자열|null, "amount": 문자열|null, "unit": 문자열|null}...],
                    "scale": [문자열...], "foods": [[{"name","amount","unit"}...]...]}.
출력: {"keys": [[kind, value, unit]...], "units": [...], "texts": [as_text(amount)...],
       "scale": [문자열 | "error"...], "summaries": [...]} (ensure_ascii).
실제 backend 함수를 import 한다 (테스트 이미지 작업 디렉터리 /srv).
"""
import json, os, sys
sys.path.insert(0, "/srv")
# 모듈 import 가 Settings 를 읽는다 — 연결은 하지 않으므로 값은 아무거나다
for k in ("DB_URL", "DB_USER", "DB_PASSWORD"):
    os.environ.setdefault(k, "localhost:5432/x" if k == "DB_URL" else "x")
from decimal import Decimal
from app.services.meal import (
    _amount_key, _compare_text, _as_text, _canonical_unit, _summarize_foods, SelectedFood,
)
from app.schemas.meal import _to_column_scale

def dec(s):
    return None if s is None else Decimal(s)

data = json.load(sys.stdin)
keys, units, texts = [], [], []
for c in data["amounts"]:
    keys.append(list(_amount_key(dec(c["g"]), dec(c["amount"]), c["unit"])))
    units.append(_canonical_unit(c["unit"]))
    texts.append(_as_text(dec(c["amount"])))
scale = []
for s in data["scale"]:
    try:
        scale.append(str(_to_column_scale(Decimal(s))))
    except Exception:
        scale.append("error")
summaries = [
    _summarize_foods([SelectedFood("x", f["name"], Decimal(f["amount"]), f["unit"]) for f in foods])
    for foods in data["foods"]
]
json.dump({"keys": keys, "units": units, "texts": texts, "scale": scale, "summaries": summaries}, sys.stdout)
