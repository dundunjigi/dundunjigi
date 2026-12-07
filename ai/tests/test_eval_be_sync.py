"""AI 사본 상수(`app/short_feedback.py`)가 BE 기준값 파일(`backend-java/contract/be-rules.json`)과 같은지.

ai 는 BE 에 의존하지 않는다(절대 규칙 1). 그래서 BE 코드를 import 하지 않고 BE 가 소유한 파일을 읽는다.
파일과 Java 코드가 같은지는 BE 의 `BeRulesFileTest` 가 본다. 둘이 이어져 BE 가 기준을 바꾸고 AI 사본을
안 맞추는 drift 를 잡는다. 테스트 이름의 `r<번호>` 는 계획 §6-4 명세표 행 번호다.

파일이 없으면 skip 이 아니라 실패한다 (결정 H). 항목이 없으면 예외를 낸다 — 조용히 통과하지 않는다.
"""

from __future__ import annotations

from decimal import Decimal

import pytest

from app.schemas import Stage
from app.short_feedback import BE_RULE_VERSION, MEALS_PER_DAY, _FIBER_G_PER_DAY, _SODIUM_MG_PER_DAY
from tests import be_rules


# ─────────────────────────── 사본 일치 (회귀) ───────────────────────────


def test_r103_rule_version_matches_be():
    """행 103 — 규칙 버전 사본이 기준값 파일의 `stageRuleVersion` 과 같다. 다르면 아래 숫자 사본도 낡았을 수 있다."""
    assert BE_RULE_VERSION == be_rules.text(be_rules.load(), "stageRuleVersion")


def test_r104_meals_per_day_matches_be():
    """행 104 — 끼니 수 사본이 기준값 파일의 `mealsPerDay` 와 같다. 끼니 목표 · 한도가 이 수로 나뉜다."""
    assert MEALS_PER_DAY == be_rules.integer(be_rules.load(), "mealsPerDay")


def test_r105_sodium_per_day_matches_be():
    """행 105 — 하루 나트륨 기준 사본이 기준값 파일의 `sodiumMgPerDay` 와 같다."""
    assert _SODIUM_MG_PER_DAY == pytest.approx(float(be_rules.decimal(be_rules.load(), "sodiumMgPerDay")))


def test_r105a_sodium_per_stage_matches_ai_constant():
    """행 105a — 기준값 파일의 단계별 나트륨 기준이 모두 AI 의 단계 무관 상수와 같다 (게이트 ⓒ-R4).

    AI 는 나트륨 한도를 단계와 상관없이 `_SODIUM_MG_PER_DAY` 하나로 계산한다. BE 가 한 단계만 다른 값으로
    바꾸면 행 105(공통 값 비교)는 그대로 통과하는데 그 단계의 OVER 판정만 BE 화면과 어긋난다.
    """
    be = be_rules.stage_values(be_rules.load(), "sodiumMg")
    drifted = {stage: v for stage, v in be.items() if float(v) != pytest.approx(_SODIUM_MG_PER_DAY)}
    assert drifted == {}


@pytest.mark.parametrize("stage", list(Stage), ids=lambda s: s.value)
def test_r106_fiber_per_stage_matches_be(stage):
    """행 106′ — 단계별 하루 식이섬유 기준이 기준값 파일과 Decimal 로 정확히 같다 (INITIAL 만 ×2/3).

    양쪽 모두 Decimal 이다 — float 로 바꾸거나 근사로 비교하지 않는다.
    """
    be = be_rules.stage_values(be_rules.load(), "fiberG")
    assert stage.value in be, f"기준값 파일에 {stage.value} 가 없다"
    assert _FIBER_G_PER_DAY[stage] == be[stage.value]


def test_r106a_stage_names_match_be():
    """행 106a — 기준값 파일의 단계 이름 집합이 AI `Stage` 이름 집합과 같다 (게이트 ⓒ-R4).

    행 106 은 AI 단계마다 BE 를 찾을 뿐이라, BE 에 단계가 추가되면 잡지 못한다. 추가된 단계의 요청은
    AI 에서 422 가 되거나 `_FIBER_G_PER_DAY` 에서 KeyError 가 난다.
    """
    assert set(be_rules.stage_values(be_rules.load(), "fiberG")) == {stage.value for stage in Stage}


# ─────────────────────────── 읽기 함수 자기 검사 ───────────────────────────


_DRIFTED = (
    '{"stageRuleVersion": "v9", "mealsPerDay": 4, "stages": {'
    '"INITIAL": {"fiberG": "15", "sodiumMg": "2300"}, "EXTRA": {"fiberG": "20", "sodiumMg": "2000"}}}'
)


def _drifted(tmp_path) -> dict:
    path = tmp_path / "be-rules.json"
    path.write_text(_DRIFTED, encoding="utf-8")
    return be_rules.load(path)


@pytest.mark.parametrize(
    ("read", "expected"),
    [
        pytest.param(lambda r: be_rules.text(r, "stageRuleVersion"), "v9", id="rule-version"),
        pytest.param(lambda r: be_rules.integer(r, "mealsPerDay"), 4, id="meals-per-day"),
        pytest.param(lambda r: be_rules.stage_values(r, "fiberG"),
                     {"INITIAL": Decimal("15"), "EXTRA": Decimal("20")}, id="stage-fiber"),
        pytest.param(lambda r: be_rules.stage_values(r, "sodiumMg"),
                     {"INITIAL": Decimal("2300"), "EXTRA": Decimal("2000")}, id="stage-sodium"),
        pytest.param(lambda r: set(be_rules.stage_values(r, "fiberG")), {"INITIAL", "EXTRA"}, id="stage-names"),
    ],
)
def test_r107_reader_reads_drifted_values(read, expected, tmp_path):
    """행 107 — 읽기 함수가 파일의 바뀐 값을 그대로 읽는다. 고정값을 돌려주면 drift 를 못 잡는다."""
    assert read(_drifted(tmp_path)) == expected


@pytest.mark.parametrize(
    "read",
    [
        pytest.param(lambda tmp: be_rules.text({}, "stageRuleVersion"), id="missing-key"),
        pytest.param(lambda tmp: be_rules.decimal({"x": 2300}, "x"), id="number-instead-of-string"),
        pytest.param(lambda tmp: be_rules.integer({"x": True}, "x"), id="bool-instead-of-int"),
        pytest.param(lambda tmp: be_rules.texts({"x": []}, "x"), id="empty-list"),
        pytest.param(lambda tmp: be_rules.stage_values({"stages": {}}, "fiberG"), id="empty-stages"),
        pytest.param(lambda tmp: be_rules.load(tmp / "nope.json"), id="missing-file"),
    ],
)
def test_r108_reader_never_passes_silently(read, tmp_path):
    """행 108 — 항목이나 파일이 없거나 모양이 다르면 조용히 통과하지 않는다."""
    try:
        value = read(tmp_path)
    except (LookupError, ValueError, FileNotFoundError):
        return
    except BaseException as exc:  # pytest.skip 등 — 읽기 함수가 조용히 빠져나간 것이다
        pytest.fail(f"읽기 함수가 예외 대신 {type(exc).__name__} 로 빠져나갔다")
    pytest.fail(f"읽기 함수가 실패 대신 값 {value!r} 를 돌려줬다")
