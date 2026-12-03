package com.dundunjigi.be.domain.feedback;

/** Queue type shared by confirm, feedback retry and the feedback worker. */
public final class FeedbackTask {
    public static final String TYPE = "feedback.meal";

    private FeedbackTask() {}
}
