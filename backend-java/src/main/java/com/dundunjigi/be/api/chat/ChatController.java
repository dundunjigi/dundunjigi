package com.dundunjigi.be.api.chat;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.ApiError;
import com.dundunjigi.be.core.error.ErrorCode;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticStrings;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.core.web.JsonBodyFilter;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import com.dundunjigi.be.service.chat.ChatException;
import com.dundunjigi.be.service.chat.ChatService;
import com.dundunjigi.be.service.chat.ConversationView;
import com.dundunjigi.be.service.chat.SendMessageView;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 챗봇 API. 정본 backend/app/api/v1/endpoints/chat.py. */
@RestController
@RequestMapping("/api/v1/chat/conversations")
public class ChatController {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ChatService chats;

    public ChatController(ChatService chats) {
        this.chats = chats;
    }

    /**
     * 본문은 생략할 수 있다. 바이트로 받는다 — {@code JsonNode} 로 받으면 빈 {@code text/plain} 본문이 422 가 되는데
     * FastAPI 는 빈 본문이면 Content-Type 과 무관하게 "없음" 이다.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ConversationView> start(@CurrentUserId UUID userId,
            @RequestBody(required = false) byte[] body, HttpServletRequest request) {
        UUID mealId = mealId(body, request.getContentType());
        return ApiResponse.ok(guarded(() -> chats.start(userId, mealId)));
    }

    @GetMapping("/latest")
    public ApiResponse<ConversationView> latest(@CurrentUserId UUID userId) {
        return response(chats.latest(userId));
    }

    @GetMapping("/{conversationId}")
    public ApiResponse<ConversationView> get(@CurrentUserId UUID userId, @PathVariable String conversationId) {
        UUID id = parseUuid(conversationId, "conversationId");
        return response(guarded(() -> chats.get(userId, id)));
    }

    @PostMapping("/{conversationId}/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<SendMessageView> send(@CurrentUserId UUID userId, @PathVariable String conversationId,
            @RequestBody JsonNode body) {
        UUID id = parseUuid(conversationId, "conversationId");
        String text = text(BodyReader.of(body, "text").get("text"));
        return ApiResponse.ok(guarded(() -> chats.send(userId, id, text)));
    }

    private static String text(JsonNode value) {
        if (value == null || !value.isString()) {
            throw new RequestValidationError("text", value == null ? "missing" : "string_type");
        }
        // 짝 없는 surrogate 는 pydantic 이 422 로 거부한다. 그냥 두면 JDBC 가 '?' 로 바꿔 저장한다.
        if (value.asString().codePoints().anyMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
            throw new RequestValidationError("text", "string_unicode");
        }
        String text = PydanticStrings.strip(value.asString());
        int length = PydanticStrings.length(text);
        if (length < 1 || length > 500) {
            throw new RequestValidationError("text", "string_length");
        }
        return text;
    }

    private static UUID mealId(byte[] body, String contentType) {
        if (body == null || body.length == 0) {
            return null;
        }
        if (!JsonBodyFilter.isJsonLike(contentType)) {
            throw new RequestValidationError("body", "model_attributes_type");
        }
        JsonNode node;
        try {
            node = JSON.readTree(body);
        } catch (JacksonException e) {
            throw new RequestValidationError("body", "json_invalid");
        }
        if (node.isNull()) {
            return null;
        }
        JsonNode value = BodyReader.of(node, "mealId").present("mealId");
        return value == null ? null : parseUuid(value.isString() ? value.asString() : null, "mealId");
    }

    private static UUID parseUuid(String raw, String field) {
        return PydanticUuidString.parse(raw).orElseThrow(() -> new RequestValidationError(field, "uuid_parsing"));
    }

    /** 마지막 메시지가 BLOCKED 면 200 에 코드를 싣는다. 폴링 대상은 방금 보낸 질문의 답이라 마지막만 본다. */
    private static ApiResponse<ConversationView> response(ConversationView view) {
        if (view != null && !view.messages().isEmpty()
                && view.messages().getLast().safetyStatus() == SafetyStatus.BLOCKED) {
            return ApiResponse.okWithCode(view, ErrorCode.MEDICAL_QUESTION_DETECTED,
                    "의료 판단이 필요한 질문이라 답변 대신 상담을 안내해요.");
        }
        return ApiResponse.ok(view);
    }

    private static <T> T guarded(Supplier<T> action) {
        try {
            return action.get();
        } catch (ChatException ex) {
            throw switch (ex.reason()) {
                case USER_NOT_FOUND -> new ApiError(ErrorCode.USER_NOT_FOUND, ex.getMessage(), 404);
                case NOT_FOUND -> new ApiError(ErrorCode.NOT_FOUND, ex.getMessage(), 404);
                case REPLY_IN_PROGRESS -> new ApiError(ErrorCode.CONFLICT, ex.getMessage(), 409);
            };
        }
    }
}
