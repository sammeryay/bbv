package dev.bbv;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-player ability timers for every vow (kept in memory). */
public final class VowState {

    public enum Phase { READY, ACTIVE, COOLDOWN }

    public record Status(Phase phase, long remainingMs) { }

    private final Map<UUID, long[]> cooldownUntil = new HashMap<>();
    private final Map<UUID, long[]> activeUntil = new HashMap<>();

    private static int index(VowType type) {
        return type.ordinal();
    }

    public Status status(UUID id, VowType type) {
        long now = System.currentTimeMillis();
        int i = index(type);
        long[] act = activeUntil.get(id);
        long[] cd = cooldownUntil.get(id);
        if (act != null && now < act[i]) {
            return new Status(Phase.ACTIVE, act[i] == Long.MAX_VALUE ? 0 : act[i] - now);
        }
        if (cd != null && now < cd[i]) {
            return new Status(Phase.COOLDOWN, cd[i] - now);
        }
        return new Status(Phase.READY, 0);
    }

    /** The ability is running; the slot shows "Active" until {@link #finish} is called. */
    public void begin(UUID id, VowType type) {
        activeUntil.computeIfAbsent(id, k -> new long[VowType.values().length])[index(type)] = Long.MAX_VALUE;
    }

    /** The ability is over: the cooldown starts from now. */
    public void finish(UUID id, VowType type, long cooldownMs) {
        long[] act = activeUntil.get(id);
        if (act != null) {
            act[index(type)] = 0;
        }
        cooldownUntil.computeIfAbsent(id, k -> new long[VowType.values().length])[index(type)]
                = System.currentTimeMillis() + cooldownMs;
    }

    public void resetAll(UUID id) {
        cooldownUntil.remove(id);
        activeUntil.remove(id);
    }

    /** 9s, 1m, 1m 30s ... */
    public static String formatTime(long ms) {
        long secs = (ms + 999) / 1000;
        if (secs < 60) {
            return secs + "s";
        }
        long m = secs / 60;
        long s = secs % 60;
        return s == 0 ? m + "m" : m + "m " + s + "s";
    }
}
