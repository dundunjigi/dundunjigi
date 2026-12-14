package com.dundunjigi.be.service.chat;

import java.util.UUID;

public record SendMessageView(ChatMessageView userMessage, UUID assistantMessageId, int pollIntervalMs, int timeoutMs) {}
