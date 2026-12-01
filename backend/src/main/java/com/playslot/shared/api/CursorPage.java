package com.playslot.shared.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** A cursor is opaque to clients. A null next cursor marks the last page. */
public record CursorPage<T>(List<T> items, String nextCursor, Instant asOf) {

    public CursorPage {
        items = List.copyOf(items);
        Objects.requireNonNull(asOf, "asOf");
    }
}
