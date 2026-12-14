package com.dundunjigi.be.domain.user;

/** 위장관 증상 종류. DB 에는 enum 이 없고(JSONB) API 에서만 검증한다. Python schemas/user_state.py 와 같다. */
public enum GiSymptomCode { NAUSEA, VOMITING, HEARTBURN, CONSTIPATION, DIARRHEA, BLOATING, ABDOMINAL_PAIN }
