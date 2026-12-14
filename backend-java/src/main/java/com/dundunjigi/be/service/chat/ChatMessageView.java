package com.dundunjigi.be.service.chat;

import com.dundunjigi.be.domain.chat.ChatMessageRole;
import com.dundunjigi.be.domain.chat.ChatMessageStatus;
import com.dundunjigi.be.domain.feedback.SafetyStatus;
import java.util.List;
import java.util.UUID;

public record ChatMessageView(UUID messageId, ChatMessageRole role, ChatMessageStatus status, String text,
        List<FoodCardView> foodCards, SafetyStatus safetyStatus, String createdAt) {}
