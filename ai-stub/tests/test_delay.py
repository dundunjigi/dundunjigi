from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

import main
from main import app

client = TestClient(app)

ANALYZE = {
    "mealId": "meal_456",
    "mealType": "LUNCH",
    "eatenAt": "2026-08-21T12:40:00+09:00",
    "stage": "MAINTENANCE",
    "rawText": "김밥 한 줄",
}
SHORT_MEAL = {
    "scope": "MEAL",
    "userId": "user_1",
    "mealId": "meal_456",
    "stage": "MAINTENANCE",
    "qqs": {"quantity": 75, "quality": 80, "satiety": 68},
}


@pytest.fixture
def slept(monkeypatch):
    calls: list[float] = []
    monkeypatch.setattr(main.time, "sleep", lambda s: calls.append(s))
    return calls


def test_no_delay_by_default(monkeypatch, slept):
    for name in ("STUB_DELAY_ANALYZE_MS", "STUB_DELAY_SHORT_FEEDBACK_MS", "STUB_DELAY_JITTER_MS"):
        monkeypatch.delenv(name, raising=False)

    assert client.post("/analyze-meal", json=ANALYZE).status_code == 200
    assert slept == []


def test_analyze_sleeps_its_own_delay(monkeypatch, slept):
    monkeypatch.setenv("STUB_DELAY_ANALYZE_MS", "5000")
    monkeypatch.setenv("STUB_DELAY_SHORT_FEEDBACK_MS", "3000")
    monkeypatch.delenv("STUB_DELAY_JITTER_MS", raising=False)

    client.post("/analyze-meal", json=ANALYZE)
    client.post("/short-feedback", json=SHORT_MEAL)

    assert slept == [5.0, 3.0]


def test_jitter_stays_within_range(monkeypatch, slept):
    monkeypatch.setenv("STUB_DELAY_ANALYZE_MS", "1000")
    monkeypatch.setenv("STUB_DELAY_JITTER_MS", "200")

    for _ in range(20):
        client.post("/analyze-meal", json=ANALYZE)

    assert all(0.8 <= s <= 1.2 for s in slept)


def test_health_never_sleeps(monkeypatch, slept):
    monkeypatch.setenv("STUB_DELAY_ANALYZE_MS", "5000")

    client.get("/health")

    assert slept == []


def test_bad_value_is_rejected_at_request(monkeypatch, slept):
    monkeypatch.setenv("STUB_DELAY_ANALYZE_MS", "abc")

    with pytest.raises(ValueError):
        client.post("/analyze-meal", json=ANALYZE)
