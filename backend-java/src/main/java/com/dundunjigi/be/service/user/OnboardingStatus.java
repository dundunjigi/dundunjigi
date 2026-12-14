package com.dundunjigi.be.service.user;

/** FE 진입 화면. DB 컬럼이 아니라 파생값. 정본 backend/app/schemas/user.py::OnboardingStatus. */
public enum OnboardingStatus { PROFILE_REQUIRED, MEDICATION_REQUIRED, READY }
