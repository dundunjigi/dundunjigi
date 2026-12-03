"""datetime.fromisoformat 대조 — Java PythonIsoFormatParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON 문자열 배열. 출력: 표준출력 JSON 배열 (ensure_ascii — 고아 서로게이트도 이스케이프로 나간다).
"""
import json, sys
from datetime import datetime
out = []
for s in json.load(sys.stdin):
    try:
        d = datetime.fromisoformat(s)
        off = d.utcoffset()
        out.append({"ok": True, "iso": d.isoformat(), "naive": d.tzinfo is None,
                    "offset_us": None if off is None else (off.days * 86400 + off.seconds) * 1_000_000 + off.microseconds})
    except ValueError:
        out.append({"ok": False})
json.dump(out, sys.stdout)
