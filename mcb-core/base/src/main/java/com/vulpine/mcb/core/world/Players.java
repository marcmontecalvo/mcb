package com.vulpine.mcb.core.world;

import java.util.Objects;
import java.util.Optional;

/** Who is online and where: people and our bodies, in every dimension. A job decides for itself what it may know of them. */
public interface Players {
    /** The player of that name (case does not matter); empty while nobody of that name is online. */
    Optional<Player> find(String name);

    /** The player one of our bodies is; empty while it has none (dead, despawned). */
    Optional<Player> body(String bodyId);

    /** Somebody online: the exact feet position, and whether something carries them. */
    record Player(String name, String dimension, double x, double y, double z, boolean onGround) {
        /** Feet a hair under a block's top (float error) stand on it. */
        private static final double FEET_EPSILON = 1e-6;

        public Player {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(dimension, "dimension");
        }

        /** The cell the feet are in; on a slab, the slab's own. */
        public Cell cell() {
            return new Cell((int) Math.floor(x), (int) Math.floor(y + FEET_EPSILON), (int) Math.floor(z));
        }

        public double distanceTo(double px, double py, double pz) {
            return Math.sqrt((x - px) * (x - px) + (y - py) * (y - py) + (z - pz) * (z - pz));
        }
    }
}
