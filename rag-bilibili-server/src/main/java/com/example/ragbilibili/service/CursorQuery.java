package com.example.ragbilibili.service;

import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;

public final class CursorQuery {
    private CursorQuery() {
    }

    public static void validate(Long beforeId, int limit, String query) {
        if (limit < 1 || limit > 100 || (beforeId != null && beforeId < 1)
                || (query != null && query.length() > 100)) {
            throw new BusinessException(ErrorCode.PARAM_ERROR);
        }
    }

    public static String normalizeQuery(String query) {
        return query == null || query.isBlank() ? null : query.trim();
    }
}
