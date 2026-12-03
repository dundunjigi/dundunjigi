"""int(str) 대조 — Java PythonIntParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON 배열 (문자열). 출력: 표준출력 JSON 배열 — int(s) 의 10진 문자열, ValueError 면 null (ensure_ascii).
"""
import json, sys
out = []
for s in json.load(sys.stdin):
    try:
        out.append(str(int(s)))
    except ValueError:
        out.append(None)
json.dump(out, sys.stdout)
