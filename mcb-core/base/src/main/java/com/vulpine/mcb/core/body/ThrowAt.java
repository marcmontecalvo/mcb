package com.vulpine.mcb.core.body;

import java.util.Objects;

/** Where a thrown potion goes: at the body's feet, at an entity (the body leads a moving one), or at a point. */
public record ThrowAt(Kind kind, String entity, double x, double y, double z) {
    public enum Kind { SELF, ENTITY, POINT }

    /** At the body's own feet. */
    public static final ThrowAt SELF = new ThrowAt(Kind.SELF, null, 0, 0, 0);

    public ThrowAt {
        Objects.requireNonNull(kind, "kind");
        if ((kind == Kind.ENTITY) != (entity != null)) throw new IllegalArgumentException("only an entity target names an entity: " + kind);
    }

    public static ThrowAt entity(String uuid) {
        return new ThrowAt(Kind.ENTITY, Objects.requireNonNull(uuid, "uuid"), 0, 0, 0);
    }

    public static ThrowAt point(double x, double y, double z) {
        return new ThrowAt(Kind.POINT, null, x, y, z);
    }
}
