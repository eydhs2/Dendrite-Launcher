package org.dendrite.core.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 可推进的测试时钟。
 *
 * <p>缓存 TTL 判定必须用可控时钟测（不能真的 sleep 6 小时），
 * 同时 {@link #millis()} 与 {@link #instant()} 保持一致。
 */
public final class MutableClock extends Clock {

    private long millis;
    private final ZoneId zone;

    public MutableClock(long millis) {
        this(millis, ZoneOffset.UTC);
    }

    private MutableClock(long millis, ZoneId zone) {
        this.millis = millis;
        this.zone = zone;
    }

    /** 前进指定时长。 */
    public void advance(Duration duration) {
        millis += duration.toMillis();
    }

    public void setMillis(long newMillis) {
        millis = newMillis;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
        return new MutableClock(millis, newZone);
    }

    @Override
    public long millis() {
        return millis;
    }

    @Override
    public Instant instant() {
        return Instant.ofEpochMilli(millis);
    }
}
