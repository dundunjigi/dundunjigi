package com.dundunjigi.be.api.feedback;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticInt;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.service.feedback.FeedbackException;
import com.dundunjigi.be.service.feedback.FeedbackService;
import com.dundunjigi.be.service.feedback.MealFeedbackView;
import com.dundunjigi.be.service.feedback.SatietyCheckin;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Meal feedback, retry, suggestion replacement and satiety check-ins. */
@RestController
@RequestMapping("/api/v1/meals/{mealId}")
public class FeedbackController {

    private final FeedbackService feedback;

    public FeedbackController(FeedbackService feedback) {
        this.feedback = feedback;
    }

    @GetMapping("/feedback")
    public ApiResponse<MealFeedbackView> get(@CurrentUserId UUID userId, @PathVariable String mealId) {
        UUID id = parseUuid(mealId, "mealId");
        return response(guarded(() -> feedback.getFeedback(userId, id)));
    }

    @PostMapping("/feedback/retry")
    public ApiResponse<MealFeedbackView> retry(@CurrentUserId UUID userId, @PathVariable String mealId) {
        UUID id = parseUuid(mealId, "mealId");
        return response(guarded(() -> feedback.retryFeedback(userId, id)));
    }

    @PutMapping("/feedback/suggestions")
    public ApiResponse<MealFeedbackView> replace(@CurrentUserId UUID userId, @PathVariable String mealId,
                                                @RequestBody JsonNode body) {
        JsonNode card = BodyReader.of(body, "foodCardId").get("foodCardId");
        if (card == null) {
            throw new RequestValidationError("foodCardId", "missing");
        }
        UUID cardId = parseUuid(card.isString() ? card.asString() : null, "foodCardId");
        UUID id = parseUuid(mealId, "mealId");
        return ApiResponse.ok(guarded(() -> feedback.replaceSuggestion(userId, id, cardId)));
    }

    @PostMapping("/satiety-checkins")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SatietyCheckin> checkin(@CurrentUserId UUID userId, @PathVariable String mealId,
                                              @RequestBody JsonNode body) {
        BodyReader fields = BodyReader.of(body, "checkinOffsetHours", "satietyPct", "hungerReturnMinutes", "comment");
        int hours = boundedInt(fields, "checkinOffsetHours", 48, true);
        int pct = boundedInt(fields, "satietyPct", 100, true);
        Integer minutes = boundedInt(fields, "hungerReturnMinutes", 2880, false);
        String comment = comment(fields.present("comment"));
        UUID id = parseUuid(mealId, "mealId");
        return ApiResponse.ok(guarded(() -> feedback.addCheckin(userId, id, hours, pct, minutes, comment)));
    }

    private static Integer boundedInt(BodyReader fields, String field, int max, boolean required) {
        Integer value = PydanticInt.parse(fields.get(field), field);
        if (value == null && required) {
            throw new RequestValidationError(field, "missing");
        }
        if (value != null && (value < 0 || value > max)) {
            throw new RequestValidationError(field, "range");
        }
        return value;
    }

    private static String comment(JsonNode field) {
        if (field == null) {
            return null;
        }
        if (!field.isString()) {
            throw new RequestValidationError("comment", "string_type");
        }
        String text = field.asString();
        if (text.codePointCount(0, text.length()) > 500) {
            throw new RequestValidationError("comment", "string_too_long");
        }
        return text;
    }

    private static UUID parseUuid(String raw, String field) {
        return PydanticUuidString.parse(raw).orElseThrow(() -> new RequestValidationError(field, "uuid_parsing"));
    }

    private static ApiResponse<MealFeedbackView> response(MealFeedbackView view) {
        if (view.safetyStatus() == SafetyStatus.BLOCKED) {
            return ApiResponse.okWithCode(view, ErrorCode.MEDICAL_QUESTION_DETECTED,
                    "의료 판단이 필요한 내용이라 피드백 대신 상담을 안내해요.");
        }
        return ApiResponse.ok(view);
    }

    private static <T> T guarded(Supplier<T> action) {
        try {
            return action.get();
        } catch (FeedbackException ex) {
            throw switch (ex.reason()) {
                case NOT_FOUND -> new ApiError(ErrorCode.NOT_FOUND, ex.getMessage(), 404);
                case NOT_CONFIRMED -> new ApiError(ErrorCode.NOT_CONFIRMED, ex.getMessage(), 409);
                case CONFLICT -> new ApiError(ErrorCode.CONFLICT, ex.getMessage(), 409);
            };
        }
    }
}
