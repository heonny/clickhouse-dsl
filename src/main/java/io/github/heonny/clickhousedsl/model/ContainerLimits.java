package io.github.heonny.clickhousedsl.model;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Bounds the work of copying one nested container.
 *
 * <p>Depth alone does not bound it: a list that holds the same list twice doubles at every level.
 */
final class ContainerLimits {

    private static final int MAX_DEPTH = 100;
    private static final int MAX_ELEMENTS = 1_000_000;

    private final Set<Object> primitiveArrays = Collections.newSetFromMap(new IdentityHashMap<>());
    private long elements;

    void enter(int depth) {
        if (depth >= MAX_DEPTH) {
            throw new IllegalArgumentException(
                "Containers must not nest deeper than " + MAX_DEPTH + " levels or contain themselves");
        }
    }

    /** A primitive array costs what the caller already allocated, so only its repetitions count. */
    void addPrimitiveArray(Object array, int length) {
        if (!primitiveArrays.add(array)) {
            addElements(length);
        }
    }

    void addElements(int count) {
        elements += count;
        if (elements > MAX_ELEMENTS) {
            throw new IllegalArgumentException(
                "Containers must not hold more than " + MAX_ELEMENTS + " elements in total, counting repeated elements each time");
        }
    }
}
