"""base64.urlsafe_b64* 대조 — Java PythonBase64ParityTest 가 같은 입력으로 비교한다.

입력: 표준입력 JSON {"decode": [문자열...], "encode": [hex...]}.
출력: {"decode": [결과 hex 또는 None(ValueError — binascii.Error · UnicodeEncodeError)], "encode": [문자열...]}.
decode 는 backend/app/services/meal.py::decode_cursor 와 같게 str 을 .encode() 해서 넘긴다.
"""
import base64, json, sys
cases = json.load(sys.stdin)
decoded = []
for s in cases["decode"]:
    try:
        decoded.append(base64.urlsafe_b64decode(s.encode()).hex())
    except ValueError:
        decoded.append(None)
encoded = [base64.urlsafe_b64encode(bytes.fromhex(h)).decode() for h in cases["encode"]]
json.dump({"decode": decoded, "encode": encoded}, sys.stdout)
