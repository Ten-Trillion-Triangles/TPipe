package com.TTT.Native;

import kotlin.time.DurationKt;
import kotlin.time.DurationUnit;

/**
 * Keeps the ABI's millisecond JSON contract separate from Kotlin Duration's
 * inline-class raw storage representation. This is used only by the
 * reflection-based optional TraceServer adapter; TraceServer itself remains
 * unchanged.
 */
public final class KotlinDurationBridge {
    private static final long NEGATIVE_INFINITY_RAW = Long.MIN_VALUE + 3L;

    private KotlinDurationBridge() {
    }

    /** Encodes whole milliseconds using Kotlin's supported Duration storage. */
    public static long fromWholeMilliseconds(long milliseconds) {
        return DurationKt.toDuration(milliseconds, DurationUnit.MILLISECONDS);
    }

    /** Decodes a Kotlin Duration raw value to the public whole-millisecond view. */
    public static long toWholeMilliseconds(long rawValue) {
        if (rawValue == Long.MAX_VALUE) return Long.MAX_VALUE;
        if (rawValue == NEGATIVE_INFINITY_RAW) return Long.MIN_VALUE;
        long value = rawValue >> 1;
        return (rawValue & 1L) == 0L ? value / 1_000_000L : value;
    }
}
