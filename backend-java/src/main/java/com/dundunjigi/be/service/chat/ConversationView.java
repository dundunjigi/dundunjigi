package com.dundunjigi.be.service.chat;

import java.util.List;
import java.util.UUID;

public record ConversationView(UUID conversationId, UUID mealId, List<ChatMessageView> messages) {}
