package com.dundunjigi.be.worker;

import java.util.Map;

/** AI 를 부르지 않고 끝낸다. {@code result} 는 {@code task_queue.result} 에 남는다. */
public record Skip(Map<String, Object> result) {}
