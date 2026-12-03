"""목록 cursor 대조 — Java MealCursorParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON {"decode": [cursor 문자열...], "encode": [[isoformat 문자열, uuid 문자열]...]}.
출력: {"decode": [[datetime.isoformat(), str(uuid)] 또는 None(ValueError)...], "encode": [cursor...]} (ensure_ascii).
실제 backend 함수를 import 한다 (테스트 이미지 작업 디렉터리 /srv).
"""
import json, os, sys
sys.path.insert(0, "/srv")
# 모듈 import 가 Settings 를 읽는다 — 연결은 하지 않으므로 값은 아무거나다
for k in ("DB_URL", "DB_USER", "DB_PASSWORD"):
    os.environ.setdefault(k, "localhost:5432/x" if k == "DB_URL" else "x")
import uuid
from datetime import datetime
from app.services.meal import decode_cursor, encode_cursor

data = json.load(sys.stdin)
decoded = []
for c in data["decode"]:
    try:
        at, mid = decode_cursor(c)
        decoded.append([at.isoformat(), str(mid)])
    except ValueError:
        decoded.append(None)
encoded = [encode_cursor(datetime.fromisoformat(iso), uuid.UUID(u)) for iso, u in data["encode"]]
json.dump({"decode": decoded, "encode": encoded}, sys.stdout)
