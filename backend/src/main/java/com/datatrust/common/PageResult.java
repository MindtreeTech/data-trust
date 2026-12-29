package com.datatrust.common;

import java.util.List;
import java.util.function.Function;

/** Contract paging shape: {@code {"items":[...],"total":n,"page":0,"size":25}}. */
public record PageResult<T>(List<T> items, long total, int page, int size) {

    public <R> PageResult<R> map(Function<T, R> fn) {
        return new PageResult<>(items.stream().map(fn).toList(), total, page, size);
    }

    public static int safePage(Integer page) {
        return page == null || page < 0 ? 0 : page;
    }

    public static int safeSize(Integer size) {
        if (size == null || size <= 0) {
            return 25;
        }
        return Math.min(size, 200);
    }
}
