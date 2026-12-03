package com.dundunjigi.be.api.home;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.time.PythonTime;
import com.dundunjigi.be.service.home.HomeService;
import com.dundunjigi.be.service.home.HomeView;
import com.dundunjigi.be.service.medication.MedicationService;
import com.dundunjigi.be.service.medication.MedicationStateView;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 홈 공개 API. 정본 backend/app/api/v1/endpoints/home.py. 투약 서비스와 홈 서비스의 조합은 이 층에서 한다. */
@RestController
@RequestMapping("/api/v1")
public class HomeController {

    private final MedicationService medications;
    private final HomeService home;
    private final Clock clock;

    public HomeController(MedicationService medications, HomeService home, Clock clock) {
        this.medications = medications;
        this.home = home;
        this.clock = clock;
    }

    /** 투약 미등록은 409 가 아니라 {@code medication: null} 이다. 시계는 한 번만 읽는다. */
    @GetMapping("/home")
    public ApiResponse<HomeView> home(@CurrentUserId UUID userId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        LocalDate today = LocalDate.ofInstant(now.toInstant(), PythonTime.KST);
        return ApiResponse.ok(home.home(userId, medicationCard(userId, today), now));
    }

    private HomeView.Medication medicationCard(UUID userId, LocalDate today) {
        MedicationStateView view;
        try {
            view = medications.current(userId, today);
        } catch (ApiError e) {
            if (e.code() != ErrorCode.STAGE_NOT_SET) {
                throw e;
            }
            return null;
        }
        // 미래 날짜의 용량 변경을 만드는 경로가 없어 doseChangeScheduled 는 늘 false 다
        return new HomeView.Medication(view.drugName(), view.doseMg(), view.doseCount(), view.stage(),
                view.nextDoseDate(), view.daysUntilNextDose(), false);
    }
}
