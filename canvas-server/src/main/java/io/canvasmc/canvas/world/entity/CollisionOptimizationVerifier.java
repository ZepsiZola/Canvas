package io.canvasmc.canvas.world.entity;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Debug aid for the entity collision optimizations. When the JVM is started with
 * {@code -Dcanvas.verifyCollisionOptimizations=true}, the side effect free fast paths also run the original
 * calculation and log every result that differs. This doubles the work of those paths and is only meant for
 * testing on copies of real worlds.
 */
public final class CollisionOptimizationVerifier {

    public static final boolean ENABLED = Boolean.getBoolean("canvas.verifyCollisionOptimizations");

    private static final Logger LOGGER = LoggerFactory.getLogger("CanvasCollisionVerifier");
    private static final long MAX_LOGGED = 1000L;
    private static final AtomicLong MISMATCHES = new AtomicLong();
    private static final AtomicLong CHECKS = new AtomicLong();

    private CollisionOptimizationVerifier() {
    }

    public static void check(final String what, final boolean matches, final Object... details) {
        final long checks = CHECKS.incrementAndGet();
        if (matches) {
            if ((checks & ((1L << 22) - 1)) == 0L) {
                LOGGER.info("{} collision optimization checks, {} mismatches", checks, MISMATCHES.get());
            }
            return;
        }
        final long mismatches = MISMATCHES.incrementAndGet();
        if (mismatches <= MAX_LOGGED) {
            LOGGER.warn("Collision optimization mismatch #{} in {}: {}", mismatches, what, Arrays.deepToString(details), new Throwable("mismatch location"));
        }
    }

    public static boolean sameBits(final double a, final double b) {
        return Double.doubleToRawLongBits(a) == Double.doubleToRawLongBits(b);
    }

    public static boolean sameBits(final float a, final float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }
}
