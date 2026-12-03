"""repr · str 대조 — Java PythonReprParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON 배열 — 원소 하나하나가 JSON 텍스트(문자열)다. 각각을 json.loads 해서 repr · str 을 낸다.
출력: 표준출력 JSON 배열 (ensure_ascii).
"""
import json, sys
out = []
for text in json.load(sys.stdin):
    v = json.loads(text)
    out.append({"repr": repr(v), "str": str(v)})
json.dump(out, sys.stdout)
