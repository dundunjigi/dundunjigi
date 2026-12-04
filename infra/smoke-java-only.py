"""Java 단독 구성(docker-compose.java-only.yml)의 전체 흐름을 한 번 돌려 본다.

    cd infra
    python smoke-java-only.py

표준 라이브러리만 쓴다. 돌 때마다 새 사용자를 만든다. AI 가 스텁이라 문장의 내용은 보지 않고,
상태가 끝까지 흘러가는지와 응답 모양을 본다. 하나라도 어긋나면 종료 코드 1.
"""

from __future__ import annotations

import base64
import datetime as dt
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

BASE = f"http://127.0.0.1:{os.environ.get('JAVA_ONLY_PORT', '8000')}"
COMPOSE = ["docker", "compose", "-f", str(Path(__file__).with_name("docker-compose.java-only.yml"))]
KST = dt.timezone(dt.timedelta(hours=9))
# 1x1 PNG
PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhWuDOQAAAABJRU5ErkJggg=="
)

# 프로필 등록이 돌려준 userId 로 바꾼다 (등록 요청의 헤더 값은 쓰이지 않는다)
USER = str(uuid.uuid4())
failures: list[str] = []


def check(label: str, ok: bool, detail: object = "") -> bool:
    print(f"  {'OK  ' if ok else 'FAIL'} {label}")
    if not ok:
        failures.append(label)
        print(f"       {str(detail)[:600]}")
    return ok


def raw(method: str, path: str, body: bytes | None = None, headers: dict | None = None):
    request = urllib.request.Request(BASE + path, data=body, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, dict(response.headers), response.read()
    except urllib.error.HTTPError as error:
        return error.code, dict(error.headers), error.read()


def api(label: str, method: str, path: str, expected: int, body: object = None,
        content: tuple[bytes, str] | None = None):
    """/api/v1 호출. 상태 코드를 확인하고 data 를 돌려준다(어긋나면 None)."""
    headers = {"X-User-Id": USER}
    payload = None
    if content is not None:
        payload, headers["Content-Type"] = content
    elif body is not None:
        payload, headers["Content-Type"] = json.dumps(body).encode(), "application/json"
    status, _, data = raw(method, "/api/v1" + path, payload, headers)
    if not check(f"{label} ({method} -> {status})", status == expected, data.decode(errors="replace")):
        return None
    return json.loads(data)["data"] if data else {}


def poll(label: str, path: str, done, timeout: float = 60.0):
    deadline = time.monotonic() + timeout
    while True:
        status, _, data = raw("GET", "/api/v1" + path, headers={"X-User-Id": USER})
        value = json.loads(data).get("data") if data else None
        if status == 200 and value is not None and done(value):
            check(label, True)
            return value
        if time.monotonic() > deadline:
            check(label, False, f"{status} {data.decode(errors='replace')}")
            return None
        time.sleep(1)


def multipart(fields: dict[str, str], image: bytes) -> tuple[bytes, str]:
    boundary = "smoke" + uuid.uuid4().hex
    parts = []
    for name, value in fields.items():
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode())
    parts.append(
        f'--{boundary}\r\nContent-Disposition: form-data; name="image"; filename="meal.png"\r\n'
        "Content-Type: image/png\r\n\r\n".encode() + image + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode())
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def at(days_ago: int, hour: int = 12) -> str:
    day = dt.datetime.now(KST).date() - dt.timedelta(days=days_ago)
    moment = dt.datetime.combine(day, dt.time(hour), KST)
    # 오늘의 시각이 아직 오지 않았으면 방금 전으로 둔다
    return min(moment, dt.datetime.now(KST) - dt.timedelta(minutes=1)).isoformat(timespec="seconds")


def compose(*args: str) -> str:
    result = subprocess.run(COMPOSE + list(args), capture_output=True, text=True, encoding="utf-8", errors="replace")
    return result.stdout + result.stderr


def sql(query: str) -> str:
    return compose("exec", "-T", "db", "psql", "-U", "glp1", "-d", "glp1_dev", "-tAc", query).strip()


def candidate(query: str) -> str | None:
    data = api(f"공공 DB 검색 '{query}'", "GET",
               "/nutrition/candidates?" + urllib.parse.urlencode({"q": query, "limit": 3}), 200)
    found = (data or {}).get("candidates") or []
    check(f"'{query}' 후보가 있다", bool(found), data)
    return found[0]["foodRefId"] if found else None


def main() -> None:
    global USER
    started = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    print("[1] 상태")
    for path in ("/health", "/health/ready"):
        status, _, data = raw("GET", path)
        check(path, status == 200, data)

    print("[2] 사용자 · 투약 · 몸 상태")
    profile = api("프로필 등록", "POST", "/users/profile", 201,
                  {"nickname": "smoke", "heightCm": 170, "weightKg": 72, "baselineIntake": 2000})
    if not profile:
        return
    USER = profile["userId"]
    today = dt.datetime.now(KST).date()
    api("투약 등록", "POST", "/medications", 200,
        {"drugName": "위고비", "doseMg": 0.25, "startedAt": str(today - dt.timedelta(days=30))})
    api("내 정보", "GET", "/users/me", 200)
    api("프로필 수정", "PATCH", "/users/me", 200, {"weightKg": 71.5})
    api("현재 투약", "GET", "/medications/current", 200)
    api("용량 이력", "GET", "/medications/dose-events", 200)
    api("몸 상태 기록", "POST", "/user-states", 201, {"weightKg": 71.5, "appetiteLevel": 2, "giSymptoms": []})
    api("최근 몸 상태", "GET", "/user-states/latest", 200)

    print("[3] 사진 식사: 업로드 → 분석 → 고치기 → 확정 → 피드백")
    created = api("사진 업로드", "POST", "/meals", 202,
                  content=multipart({"mealType": "LUNCH", "eatenAt": at(0), "satietyBeforePct": "20"}, PNG))
    if not created:
        return
    meal = created["mealId"]
    detail = poll("분석 완료(REVIEW_REQUIRED)", f"/meals/{meal}", lambda m: m["status"] != "ANALYZING")
    if not detail:
        return
    check("분석 상태가 REVIEW_REQUIRED", detail["status"] == "REVIEW_REQUIRED", detail)

    image = detail.get("imageUrl") or ""
    status, headers, data = raw("GET", image) if image.startswith("/media/") else (0, {}, b"")
    check("사진을 /media 로 받는다", status == 200 and data == PNG, f"{image} {status}")
    check("사진 Content-Type", headers.get("Content-Type") == "image/png", headers)
    inside = compose("exec", "-T", "ai-stub", "python", "-c",
                     "import sys,urllib.request;"
                     "print(len(urllib.request.urlopen('http://api:8000'+sys.argv[1]).read()))", image)
    check("AI 컨테이너에서 http://api:8000/media 로 사진을 받는다", inside.strip() == str(len(PNG)), inside)

    food = candidate("김밥")
    egg = candidate("계란")
    if not food or not egg:
        return
    items = detail["items"]
    api("음식 양 고치기", "PATCH", f"/meals/{meal}/items", 200,
        {"items": [{"itemId": i["itemId"], "displayName": i["displayName"], "amount": 150, "unit": "g"}
                   for i in items]})
    # 고친 끼니는 확정할 때까지 ANALYZING + isRecalculation 이다 (점수가 아직 유효하지 않다는 뜻)
    edited = api("고친 뒤 조회", "GET", f"/meals/{meal}", 200) or detail
    check("재계산 대기 상태", edited["status"] == "ANALYZING" and edited["isRecalculation"], edited)
    detail = edited
    for item in detail["items"]:
        api(f"영양 연결 '{item['displayName']}'", "PUT", f"/meals/{meal}/items/{item['itemId']}/nutrition", 200,
            {"foodRefId": egg if "계란" in item["displayName"] else food})
    added = api("음식 추가", "POST", f"/meals/{meal}/items", 201, {"displayName": "계란", "amount": 50, "unit": "g"})
    if added:
        api("음식 삭제", "DELETE", f"/meals/{meal}/items/{added['itemId']}", 200)
    api("확정", "POST", f"/meals/{meal}/confirm", 200, {"satietyAfterPct": 70})
    api("평가 조회", "GET", f"/meals/{meal}/evaluation", 200)
    feedback = poll("식사 피드백 READY (feedback.meal)", f"/meals/{meal}/feedback",
                    lambda f: f["feedbackStatus"] in ("READY", "FAILED"))
    check("식사 피드백 상태가 READY", bool(feedback) and feedback["feedbackStatus"] == "READY", feedback)
    api("식사 상세(평가 뒤)", "GET", f"/meals/{meal}", 200)
    api("포만감 체크인", "POST", f"/meals/{meal}/satiety-checkins", 201,
        {"checkinOffsetHours": 2, "satietyPct": 50})

    print("[4] 검색으로 고른 식사 (지난 3일) · 건너뛴 끼니 · 삭제")
    for days in (1, 2, 3):
        # 고른 음식 · 건너뛴 끼니는 기다릴 분석이 없어 201 이다
        past = api(f"{days}일 전 식사 등록", "POST", "/meals", 201,
                   {"mealType": "LUNCH", "eatenAt": at(days), "items": [{"foodRefId": food, "amount": 200, "unit": "g"}]})
        if not past:
            continue
        check(f"{days}일 전 식사는 바로 REVIEW_REQUIRED", past["status"] == "REVIEW_REQUIRED", past)
        api(f"{days}일 전 식사 확정", "POST", f"/meals/{past['mealId']}/confirm", 200, {"satietyAfterPct": 60})
        poll(f"{days}일 전 식사 피드백", f"/meals/{past['mealId']}/feedback", lambda f: f["feedbackStatus"] == "READY")
    skipped = api("건너뛴 끼니", "POST", "/meals", 201, {"mealType": "BREAKFAST", "eatenAt": at(1, 8), "skipped": True})
    if skipped:
        poll("건너뛴 끼니 피드백", f"/meals/{skipped['mealId']}/feedback", lambda f: f["feedbackStatus"] == "READY")
        api("끼니 삭제", "DELETE", f"/meals/{skipped['mealId']}", 200)

    print("[5] 화면 조회")
    api("홈", "GET", "/home", 200)
    for period in ("7d", "28d", "all"):
        api(f"대시보드 {period}", "GET", f"/dashboard?period={period}", 200)
    listed = api("식사 목록", "GET", "/meals?limit=2", 200)
    if listed and listed.get("nextCursor"):
        api("식사 목록 다음 쪽", "GET", "/meals?limit=2&cursor=" + urllib.parse.quote(listed["nextCursor"]), 200)
    api("달력", "GET", f"/meals/calendar?month={today:%Y-%m}", 200)

    print("[6] 장기 피드백 (feedback.long)")
    api("장기 피드백 조회", "GET", "/insights/long-term?period=7d", 200)
    api("장기 피드백 새로 만들기", "POST", "/insights/long-term/refresh", 202, {"period": "7d"})
    insight = poll("장기 피드백 READY", "/insights/long-term?period=7d",
                   lambda i: i["feedbackStatus"] in ("READY", "FAILED"))
    check("장기 피드백에 문장이 있다", bool(insight) and bool(insight["trendSummary"]), insight)

    print("[7] 채팅 (chat.reply)")
    conversation = api("새 대화", "POST", "/chat/conversations", 201)
    if conversation:
        cid = conversation["conversationId"]
        sent = api("질문 보내기", "POST", f"/chat/conversations/{cid}/messages", 202, {"text": "저녁에 뭘 곁들이면 좋을까요?"})
        if sent:
            answered = poll("답변 도착", f"/chat/conversations/{cid}",
                            lambda c: c["messages"][-1]["status"] != "GENERATING")
            last = answered["messages"][-1] if answered else {}
            check("답변 상태가 READY 이고 문장이 있다", last.get("status") == "READY" and bool(last.get("text")), last)
            if last.get("foodCards"):
                api("이걸로 바꾸기", "PUT", f"/meals/{meal}/feedback/suggestions", 200,
                    {"foodCardId": last["foodCards"][0]["foodCardId"]})
            else:
                check("답변에 음식 카드가 있다", False, last)
        api("최근 대화", "GET", "/chat/conversations/latest", 200)

    print("[8] 평가용 웹")
    status, headers, data = raw("GET", "/web/")
    check("/web/ 200", status == 200 and b"flutter" in data.lower(), status)
    check("/web/ no-cache", headers.get("Cache-Control") == "no-cache", headers)
    for name in re.findall(rb'src="([^"]+\.js)"', data):
        check(f"/web/{name.decode()}", raw("GET", "/web/" + name.decode())[0] == 200)
    check("/web/main.dart.js", raw("GET", "/web/main.dart.js")[0] == 200)

    print("[9] 큐 · 로그")
    counts = sql("select type || ' ' || status || ' ' || count(*) from task_queue group by type, status order by 1")
    print("       " + counts.replace("\n", "\n       "))
    check("실패 · 대기 중인 작업이 없다", "DONE" in counts and not re.search(r"FAILED|PENDING|PROCESSING", counts), counts)
    for kind in ("meal.analyze", "feedback.meal", "feedback.long", "chat.reply"):
        check(f"{kind} 가 처리됐다", f"{kind} DONE" in counts, counts)
    logs = compose("logs", "--no-color", "--since", started, "api", "worker")
    noisy = [line for line in logs.splitlines() if re.search(r"\s(ERROR|WARN)\s", line)]
    check("api · worker 로그에 ERROR · WARN 이 없다", not noisy, "\n       ".join(noisy[:15]))
    stem = image.rsplit("/", 1)[-1].split(".")[0]
    check("로그에 사진 키가 없다", bool(stem) and stem not in logs)
    check("로그에 약 이름이 없다", "위고비" not in logs)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main()
    print(f"\n실패 {len(failures)}건" + ("".join(f"\n  - {f}" for f in failures)))
    sys.exit(1 if failures else 0)
