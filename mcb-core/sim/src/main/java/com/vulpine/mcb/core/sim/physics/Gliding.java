package com.vulpine.mcb.core.sim.physics;

/**
 * Elytra flight, firework rockets and Riptide: a body that glides or is riptiding moves by its own rules in place of
 * walking or swimming. Hook points of {@link PlayerPhysics}; every method is a no-op until the gliding slice fills it in
 * (this file and its tests are that slice's own, state included).
 */
final class Gliding {
    private final PlayerPhysics body;

    Gliding(PlayerPhysics body) {
        this.body = body;
    }

    /** Whether the body flies or riptides this tick, so {@link #tick} moves it in place of walk and swim. */
    boolean active() {
        return false;
    }

    /** One tick of flight or Riptide motion (called only while {@link #active}). */
    void tick(Controls controls) {
    }
}
