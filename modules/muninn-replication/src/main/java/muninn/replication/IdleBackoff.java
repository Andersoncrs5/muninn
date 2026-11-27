package muninn.replication;

import java.time.Duration;

final class IdleBackoff {

    private final long minNanos;
    private final long maxNanos;
    private long currentNanos;

    IdleBackoff(Duration min, Duration max) {
        if (min.isNegative() || min.isZero() || max.compareTo(min) < 0) {
            throw new IllegalArgumentException("esperado 0 < min <= max");
        }
        this.minNanos = min.toNanos();
        this.maxNanos = max.toNanos();
        this.currentNanos = minNanos;
    }

    static IdleBackoff defaults() {
        return new IdleBackoff(Duration.ofMillis(1), Duration.ofMillis(50));
    }

    void pause() throws InterruptedException {
        Thread.sleep(Duration.ofNanos(currentNanos));
        currentNanos = Math.min(currentNanos * 2, maxNanos);
    }

    void reset() {
        currentNanos = minNanos;
    }
}