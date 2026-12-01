package com.playslot.shared.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record CursorPageRequest(
    @Size(min = 1, max = 2048) String cursor,
    @Min(1) @Max(100) Integer limit
) {
    public static final int DEFAULT_LIMIT = 20;

    public CursorPageRequest {
        if (limit == null) {
            limit = DEFAULT_LIMIT;
        }
    }
}
