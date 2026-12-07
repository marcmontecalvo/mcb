package com.vulpine.mcb.core.combat;

import static com.vulpine.mcb.core.job.JobPayload.bad;

import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A live tactical order for one bot, steering its fight without cancelling its job. It reads {@code auto} again
 * once {@code expiresMs} passes. Times are wall-clock milliseconds, handed in by the caller.
 */
public record Directive(
        Mode mode,
        String target,
        String ally,
        Cell position,
        String weapon,
        String reason,
        String issuedBy,
        long createdMs,
        long expiresMs) {

    /** How the order steers the bot; on the wire the lower-case name. */
    public enum Mode {
        AUTO,
        FOCUS,
        PROTECT,
        REGROUP,
        SPLIT,
        KITE,
        HOLD,
        FLANK;

        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Mode of(String wire) {
            for (Mode m : values()) if (m.wire().equals(wire)) return m;
            throw bad("mode");
        }
    }

    /** No expiry. */
    public static final long NEVER = Long.MAX_VALUE;
    /** An order without {@code ttl_s} holds this long. */
    public static final double DEFAULT_TTL_S = 25.0;

    public static final Directive AUTO = new Directive(Mode.AUTO, null, null, null, null, null, null, 0, NEVER);

    public boolean active(long nowMs) {
        return nowMs < expiresMs;
    }

    /**
     * The wire form: {@code mode}, {@code active}, whichever of {@code target ally position weapon reason issued_by}
     * are set, and {@code remaining_s} (one decimal) while an expiry exists.
     */
    public Map<String, Object> toMap(long nowMs) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode.wire());
        out.put("active", active(nowMs));
        if (target != null) out.put("target", target);
        if (ally != null) out.put("ally", ally);
        if (position != null) out.put("position", JobPayload.cellList(position));
        if (weapon != null) out.put("weapon", weapon);
        if (reason != null) out.put("reason", reason);
        if (issuedBy != null) out.put("issued_by", issuedBy);
        if (expiresMs != NEVER) {
            double left = Math.max(0, expiresMs - nowMs) / 1000.0;
            out.put("remaining_s", Math.round(left * 10) / 10.0);
        }
        return out;
    }

    /**
     * Reads an order from op arguments. {@code mode} defaults to auto (never expires); other modes expire after
     * {@code ttl_s} seconds (default 25, zero or less = until replaced). Text fields count only when strings.
     *
     * @throws IllegalArgumentException {@code bad_request}: an unknown mode, a ttl that is no number, or a
     *     {@code pos} that is not three whole numbers
     */
    public static Directive parse(Map<String, Object> args, String issuedBy, long nowMs) {
        Object rawMode = args.get("mode");
        if (rawMode != null && !(rawMode instanceof String)) throw bad("mode");
        String wire = rawMode == null || ((String) rawMode).isEmpty() ? "auto" : (String) rawMode;
        Mode mode = Mode.of(wire);
        long expires;
        Object ttl = args.get("ttl_s");
        if (mode == Mode.AUTO) {
            expires = NEVER;
        } else if (ttl == null) {
            expires = nowMs + Math.round(DEFAULT_TTL_S * 1000);
        } else {
            if (!(ttl instanceof Number n) || Double.isNaN(n.doubleValue())) throw bad("ttl_s");
            double seconds = n.doubleValue();
            expires = seconds <= 0 ? NEVER : nowMs + Math.round(seconds * 1000);
        }
        Object pos = args.containsKey("pos") ? args.get("pos") : args.get("position");
        return new Directive(
                mode,
                string(args, "target"),
                string(args, "ally"),
                pos == null ? null : JobPayload.cell(pos, "pos"),
                string(args, "weapon"),
                string(args, "reason"),
                issuedBy,
                nowMs,
                expires);
    }

    private static String string(Map<String, Object> args, String key) {
        return args.get(key) instanceof String s ? s : null;
    }
}
