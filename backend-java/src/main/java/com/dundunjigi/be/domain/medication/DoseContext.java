package com.dundunjigi.be.domain.medication;

import java.math.BigDecimal;

/**
 * {@link MedicationRules#judgeStage} 가 사다리 위치 말고 더 봐야 하는 두 값. 정본 services/medication.py::DoseContext.
 *
 * @param sameDoseStreak 현재 용량으로 연속 투약한 <b>회차</b>. 이번 회차를 포함한다. 행이 아니라 날짜에서 나온다.
 * @param previousDifferentDoseMg 직전의 <i>다른</i> 용량. 첫 용량이거나 쭉 같은 용량뿐이면 null.
 */
public record DoseContext(int sameDoseStreak, BigDecimal previousDifferentDoseMg) {}
