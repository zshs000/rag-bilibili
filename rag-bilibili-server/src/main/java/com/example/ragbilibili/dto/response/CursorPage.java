package com.example.ragbilibili.dto.response;

import java.util.List;

public record CursorPage<T>(List<T> items, Long nextCursor, boolean hasMore) {
}
