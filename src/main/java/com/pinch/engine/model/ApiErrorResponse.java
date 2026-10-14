package com.pinch.engine.model;

import java.time.Instant;

/**
 * Standardized API error contract returned across all endpoints.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String message,
        String path
) {
}
