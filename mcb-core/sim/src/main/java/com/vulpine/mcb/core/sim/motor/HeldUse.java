package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.sim.physics.Gliding;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.random.RandomGenerator;

/** What a leap uses straight under the body: a wind charge thrown down, a bucket poured on the ground or filled from it. */
public final class HeldUse {
    /** Ticks before the next wind charge (knowledge/measured/wind_lift). */
    public static final int CHARGE_COOLDOWN = 10;
    private static final double REACH = 4.5, STEEP = 85;

    /** What a new elytra lasts, a second of gliding each. */
    public static final int ELYTRA_USES = 432;

    /** A Riptide trident in a simulated hand: it is drawn in the water only, slows the keys, and throws the body when let go. */
    public static final class Trident {
        private final PlayerPhysics player;
        private int since = -1, ticks;

        public Trident(PlayerPhysics player) { this.player = player; }

        public boolean draw(int level) {
            if (level <= 0 || !player.inWater()) return false;
            since = ticks;
            player.using(true);
            return true;
        }

        public int drawn() { return since < 0 ? 0 : ticks - since; }

        public boolean loose(int level) {
            boolean thrown = drawn() >= com.vulpine.mcb.body.TideMotor.DRAW && player.gliding().riptide(level);
            lower();
            return thrown;
        }

        public void lower() {
            since = -1;
            player.using(false);
        }

        /** A tick of the game goes by. */
        public void tick() { ticks++; }
    }

    private HeldUse() { }

    /** How long a plain rocket burns. */
    public static int fuse(RandomGenerator random) {
        return Gliding.rocketLifetime(1, random.nextInt(6), random.nextInt(7));
    }

    /** Throws a charge along the look. */
    public static void charge(PlayerPhysics player, double pitch) {
        player.pitch(pitch);
        player.throwWindCharge();
    }

    /**
     * The cell a bucket acts on with the eyes straight over it: for a full one the open cell over the first block down,
     * for an empty one the first source down. Null when the look is not down, or nothing is in reach.
     */
    public static Cell under(WorldView world, PlayerPhysics player, double pitch, String bucket) {
        if (pitch < STEEP) return null;
        double eye = player.y() + player.eye();
        boolean scoop = ItemIds.BUCKET.equals(bucket);
        int x = (int) Math.floor(player.x()), z = (int) Math.floor(player.z());
        for (int y = (int) Math.floor(eye); eye - (y + 1) <= REACH; y--) {
            Cell c = new Cell(x, y, z);
            String state = world.state(c);
            if (state == null) return null;
            if (BlockState.isAir(state)) continue;
            boolean water = BlockState.name(state).equals("minecraft:water");
            if (water && !scoop) continue;
            if (water) return "0".equals(BlockState.property(state, "level")) ? c : null;
            return scoop ? null : c.offset(0, 1, 0);
        }
        return null;
    }
}
