package com.dundunjigi.be.api.meal;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.auth.CurrentUserIds;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.PydanticIntString;
import com.dundunjigi.be.core.web.PythonQuery;
import com.dundunjigi.be.domain.meal.SelectedFood;
import com.dundunjigi.be.infra.storage.FileStorage;
import com.dundunjigi.be.service.meal.MealCalendar;
import com.dundunjigi.be.service.meal.MealCreated;
import com.dundunjigi.be.service.meal.MealDeleted;
import com.dundunjigi.be.service.meal.MealNotFoundException;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.service.meal.MealList;
import com.dundunjigi.be.service.meal.MealService;
import com.dundunjigi.be.service.nutrition.FoodRefNotFoundException;
import com.dundunjigi.be.service.nutrition.NutritionSearchService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 식사 등록 · 목록 · 달력. 정본 backend/app/api/v1/endpoints/meals.py — create_meal · list_meals · get_meals_calendar.
 *
 * <p>서비스끼리 부르지 않으므로 여기서 조합한다: 고른 음식은 공공 DB 이름({@link NutritionSearchService#foodNames})을 붙여
 * 넘기고, 사진은 트랜잭션 밖에서 먼저 저장한다.
 */
@RestController
@RequestMapping("/api/v1")
public class MealController {

    static final int DEFAULT_LIMIT = 20;
    static final BigInteger MIN_LIMIT = BigInteger.ONE;
    static final BigInteger MAX_LIMIT = BigInteger.valueOf(100);
    /** {@code Query(pattern=r"^\d{4}-(0[1-9]|1[0-2])$")} — pydantic 은 Rust regex 라 {@code \d} 가 유니코드 숫자, {@code $} 는 끝만. */
    static final Pattern MONTH = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])\\z", Pattern.UNICODE_CHARACTER_CLASS);

    private final MealService meals;
    private final NutritionSearchService nutrition;
    private final FileStorage storage;
    private final CurrentUserIds currentUserIds;

    public MealController(MealService meals, NutritionSearchService nutrition, FileStorage storage,
                          CurrentUserIds currentUserIds) {
        this.meals = meals;
        this.nutrition = nutrition;
        this.storage = storage;
        this.currentUserIds = currentUserIds;
    }

    /**
     * 사진(multipart → 202, 분석은 워커) · 고른 음식(JSON items → 201 REVIEW_REQUIRED) · 식사 안 함(JSON skipped → 201
     * EVALUATED).
     *
     * <p>Python 시그니처가 {@code parsed: Depends(parse_meal_input)} → {@code user_id: Depends(get_current_user_id)} 순이라
     * <b>본문 오류(422)가 헤더(401)보다 먼저</b>다. 그래서 {@code @CurrentUserId} 를 쓰지 않고 본문을 읽은 뒤 직접 푼다.
     *
     * <p>사진은 DB 쓰기 전에 저장한다. DB 쓰기가 실패하면 파일이 고아로 남는다 — Python 도 지우지 않는다.
     */
    @PostMapping("/meals")
    public ResponseEntity<ApiResponse<MealCreated>> create(HttpServletRequest request) {
        ParsedMealInput parsed = MealInputParser.parse(request);
        UUID userId = currentUserIds.resolve(request);

        if (parsed.skipped()) {
            return ResponseEntity.status(201).body(ApiResponse.ok(
                    meals.createSkipped(userId, parsed.mealType(), parsed.eatenAt())));
        }

        if (parsed.items() != null) {
            Map<String, String> names;
            try {
                names = nutrition.foodNames(parsed.items().stream().map(SelectedFoodRequest::foodRefId).toList());
            } catch (FoodRefNotFoundException e) {
                throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
            }
            List<SelectedFood> foods = parsed.items().stream()
                    .map(i -> new SelectedFood(i.foodRefId(), names.get(i.foodRefId()), i.amount(), i.unit()))
                    .toList();
            return ResponseEntity.status(201).body(ApiResponse.ok(meals.createFromFoods(
                    userId, parsed.mealType(), parsed.eatenAt(), parsed.satietyBeforePct(), foods)));
        }

        // 여기 왔으면 사진이다. 확장자는 Python Path(filename).suffix, 없으면 .jpg
        String ext = MealInputParser.pythonSuffix(parsed.imageFilename());
        String imageKey = "meals/" + UUID.randomUUID() + (ext.isEmpty() ? ".jpg" : ext);
        storage.save(imageKey, parsed.imageBytes());
        return ResponseEntity.status(202).body(ApiResponse.ok(meals.createPhotoMeal(
                userId, parsed.mealType(), parsed.eatenAt(), imageKey, parsed.satietyBeforePct())));
    }

    /** 최신순 목록. 쿼리는 헤더(401) 뒤에 본다 (FastAPI 의존성 순서). 깨진 cursor 는 400 (서비스). */
    @GetMapping("/meals")
    public ApiResponse<MealList> list(@CurrentUserId UUID userId, HttpServletRequest request) {
        PythonQuery query = PythonQuery.parse(request.getQueryString());
        String cursor = query.get("cursor").orElse(null);
        int limit = query.get("limit").map(MealController::limit).orElse(DEFAULT_LIMIT);
        return ApiResponse.ok(meals.list(userId, cursor, limit));
    }

    /** 월별 달력 (KST). {@code month} 는 필수 · 정규식, 범위 밖 연도는 400 (서비스). */
    @GetMapping("/meals/calendar")
    public ApiResponse<MealCalendar> calendar(@CurrentUserId UUID userId, HttpServletRequest request) {
        String month = PythonQuery.parse(request.getQueryString()).get("month")
                .orElseThrow(() -> new RequestValidationError("month", "missing"));
        if (!MONTH.matcher(month).find()) {
            throw new RequestValidationError("month", "string_pattern_mismatch");
        }
        return ApiResponse.ok(meals.calendar(userId, month));
    }

    @DeleteMapping("/meals/{mealId}")
    public ApiResponse<MealDeleted> delete(@CurrentUserId UUID userId, @PathVariable String mealId) {
        UUID id = PydanticUuidString.parse(mealId)
                .orElseThrow(() -> new RequestValidationError("mealId", "uuid_parsing"));
        try {
            return ApiResponse.ok(meals.deleteMeal(userId, id));
        } catch (MealNotFoundException e) {
            throw new ApiError(ErrorCode.NOT_FOUND, e.getMessage(), 404);
        }
    }

    /** pydantic lax int + {@code ge=1, le=100}. */
    private static int limit(String raw) {
        BigInteger value = PydanticIntString.parse(raw)
                .orElseThrow(() -> new RequestValidationError("limit", "int_parsing"));
        if (value.compareTo(MIN_LIMIT) < 0 || value.compareTo(MAX_LIMIT) > 0) {
            throw new RequestValidationError("limit", "range");
        }
        return value.intValue();
    }
}
