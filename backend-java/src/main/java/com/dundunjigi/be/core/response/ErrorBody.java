package com.dundunjigi.be.core.response;

import com.dundunjigi.be.core.error.ErrorCode;

public record ErrorBody(ErrorCode code, String message) {}
