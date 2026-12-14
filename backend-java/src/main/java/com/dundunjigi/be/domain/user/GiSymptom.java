package com.dundunjigi.be.domain.user;

/** user_states.gi_symptoms 의 원소. JSON 은 {"code": "...", "severity": "..."} (Python model_dump(mode="json")). */
public record GiSymptom(GiSymptomCode code, GiSeverity severity) {}
