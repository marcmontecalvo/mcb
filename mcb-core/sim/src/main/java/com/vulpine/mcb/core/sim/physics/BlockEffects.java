package com.vulpine.mcb.core.sim.physics;

import java.util.Map;
import java.util.Set;

/**
 * What the block under or around a body does to its motion, ported from the 26.3 game code: ice and slime slipperiness,
 * slime bounce and slowdown, honey and soul sand slowing, flowing water and bubble columns. Hook points of
 * {@link PlayerPhysics}.
 *
 * <p>The game applies these at three moments, and so does this class: before the move ({@link #current}, the fluid push),
 * inside the move ({@link #afterMove}, the block speed factor; {@link #bounce}, the restitution) and after the whole tick
 * ({@link #settle}, the effects of the blocks the body stands on or in: slime step-on, honey slide, bubble columns).
 */
final class BlockEffects {
    private static final double GRAVITY = .08, AIR_DRAG = .98f;
    /** Where the game looks for the block that decides friction and the speed factor: just under the feet. */
    private static final double BELOW = .500001;

    private static final double BLUE_ICE = .989f, ICE = .98f, SLIME = .8f;
    private static final Map<String, Double> SLIPPERINESS = Map.of(
            "minecraft:ice", ICE, "minecraft:packed_ice", ICE, "minecraft:blue_ice", BLUE_ICE, "minecraft:frosted_ice", ICE,
            "minecraft:brittle_ice", ICE, "minecraft:slime_block", SLIME);
    private static final Map<String, Double> SPEED = Map.of("minecraft:soul_sand", (double) .4f, "minecraft:honey_block", (double) .4f);
    private static final Map<String, Double> JUMP = Map.of("minecraft:honey_block", .5);
    private static final Set<String> SOUL_SPEED_BLOCKS = Set.of("minecraft:soul_sand", "minecraft:soul_soil");

    private static final double WATER_PUSH = .014, WATER_FLOW_FLOOR = 9.999999747378752E-6, STILL_PUSH = .0045000000000000005, STILL = .003, PUSH_FLOOR = 1.0E-5F;
    /** The overworld's: the Nether's faster lava pushes three times as hard. */
    private static final double LAVA_PUSH = .0023333333333333335;
    private static final double SLIDE_FALL = -.05, SLIDE_START = -.13;
    /** The 0.9800000190734863 float the honey block's slide arithmetic multiplies by. */
    private static final double HONEY_DRAG = 0.9800000190734863;

    private final PlayerPhysics body;
    private int soulSpeed;

    BlockEffects(PlayerPhysics body) {
        this.body = body;
    }

    /** Soul Speed level on the boots (0 to 3). */
    void soulSpeed(int level) {
        soulSpeed = level;
    }

    /** The slipperiness multiplier of the block under the feet in place of the stone default {@code base} (0.6). */
    double friction(double base) {
        Double slip = SLIPPERINESS.get(under());
        return slip == null ? base : slip;
    }

    /** What Soul Speed adds to the walking speed attribute on soul blocks: a float amount, like the game's modifier. */
    double speedBonus() {
        return soulSpeed > 0 && SOUL_SPEED_BLOCKS.contains(under()) ? .0405f + .0105f * (soulSpeed - 1) : 0;
    }

    /**
     * The speed a body on the ground accelerates by: the game scales it by the block's grip (slippery floors give less push,
     * 0.21600002 / friction^3 whenever the block is not the default 0.6).
     */
    double groundSpeed(double speed, double base) {
        double grip = friction(base);
        float slip = (float) grip;
        return grip != base ? (float) speed * (0.21600002f / (slip * slip * slip)) : speed;
    }

    /** A factor on the jump's push from the block stood in or on (honey). */
    double jumpFactor() {
        double here = JUMP.getOrDefault(cell(0), 1.0);
        return here != 1 ? here : JUMP.getOrDefault(under(), 1.0);
    }

    /** Called after the tick's move, before gravity and drag: the block speed factor (Entity.getBlockSpeedFactor). */
    void afterMove() {
        String here = cell(0);
        double factor = SPEED.getOrDefault(here, 1.0);
        boolean fluid = body.world().waterAt(floor(body.x()), floor(body.y()), floor(body.z()));
        if (!fluid && factor == 1) factor = SPEED.getOrDefault(under(), 1.0);
        // Soul Speed carries its movement efficiency: standing on a soul block it cancels the slowing out
        if (soulSpeed > 0 && SOUL_SPEED_BLOCKS.contains(under())) factor = 1;
        if (factor != 1) {
            body.vx *= factor;
            body.vz *= factor;
        }
    }

    /**
     * The upward speed a landing on a bouncy block gives back (restituteMovementAfterCollisions): slime returns the fall unless
     * the body sneaks; {@code wanted} is the vertical move asked for, {@code moved} what the collision allowed.
     */
    double bounce(double wanted, double moved, String block) {
        double restitution = restitution(block);
        if (restitution == 0 || body.sneaking() || -wanted <= GRAVITY) return 0;
        double ratio = moved / wanted;
        return (ratio * GRAVITY - wanted) * (1 + ratio * (AIR_DRAG - 1)) * restitution;
    }

    /** The block bounceRestitution (26.3): slime gives the whole fall back, beds and shelf mushrooms three quarters. */
    private static double restitution(String block) {
        if (block == null) return 0;
        if ("minecraft:slime_block".equals(block)) return 1;
        return block.endsWith("_bed") || "minecraft:shelf_mushroom".equals(block) ? .75 : 0;
    }

    /**
     * Called in water or lava each tick, before the move: a flowing fluid pushes the body (EntityFluidInteraction). Water and
     * lava push together, and a small push that would leave the body all but still is raised to {@value #STILL_PUSH}.
     */
    void current() {
        double[] push = body.inWater() ? push(false) : new double[3];
        if (body.inLava()) {
            double[] lava = push(true);
            for (int i = 0; i < 3; i++) push[i] += lava[i];
        }
        double length = Math.sqrt(push[0] * push[0] + push[1] * push[1] + push[2] * push[2]);
        double x = body.vx + push[0], z = body.vz + push[2];
        double raise = x * x + z * z < STILL * STILL && length > PUSH_FLOOR && length < STILL_PUSH ? STILL_PUSH / length : 1;
        body.vx += push[0] * raise;
        body.vy += push[1] * raise;
        body.vz += push[2] * raise;
    }

    private double[] push(boolean lava) {
        Aabb box = body.box().inflate(-.001, -.001);
        PhysicsWorld world = body.world();
        double ax = 0, ay = 0, az = 0;
        int count = 0;
        double depth = 0; // the game keeps one running maximum across the cells it visits (x, then y, then z)
        for (int z = floor(box.minZ()); z <= floor(box.maxZ()); z++) {
            for (int y = floor(box.minY()); y <= floor(box.maxY()); y++) {
                for (int x = floor(box.minX()); x <= floor(box.maxX()); x++) {
                    double height = lava ? world.lavaSurface(x, y, z) : world.waterSurface(x, y, z);
                    if (height <= 0 || y + height < box.minY()) continue;
                    double[] flow = world.fluidFlow(x, y, z, lava);
                    depth = Math.max(y + height - body.box().minY(), depth);
                    double scale = depth < .4 ? depth : 1;
                    ax += flow[0] * scale;
                    ay += flow[1] * scale;
                    az += flow[2] * scale;
                    count++;
                }
            }
        }
        if (count == 0 || ax * ax + ay * ay + az * az < WATER_FLOW_FLOOR) return new double[3];
        double share = 1.0 / count, push = lava ? LAVA_PUSH : WATER_PUSH;
        return new double[] {ax * share * push, ay * share * push, az * share * push};
    }

    /** Called at the end of the tick: what the blocks the body stands on or in do (the game's applyEffectsFromBlocks). */
    void settle() {
        stepOn();
        // the cells are met in the direction of the last move (BlockPos.betweenCornersInDirection): falling, the top ones first
        Aabb box = body.box().inflate(-1e-5, -1e-5);
        int low = floor(box.minY()), high = floor(box.maxY());
        boolean falling = body.movedY() < 0;
        for (int x = floor(box.minX()); x <= floor(box.maxX()); x++) {
            for (int i = low; i <= high; i++) {
                int y = falling ? low + high - i : i;
                for (int z = floor(box.minZ()); z <= floor(box.maxZ()); z++) {
                    String block = body.world().blockAt(x, y, z);
                    if (block == null) continue;
                    if ("minecraft:honey_block".equals(block)) honey(x, y, z);
                    else if ("minecraft:bubble_column".equals(block)) bubbles(x, y, z);
                }
            }
        }
    }

    /** SlimeBlock.stepOn: walking on slime slows a body that is not falling hard, less the harder it presses down. */
    private void stepOn() {
        if (!body.onGround() || body.sneaking()) return;
        if (!"minecraft:slime_block".equals(body.world().landedOn(body.x(), body.y(), body.z()))) return;
        double down = Math.abs(body.vy);
        if (down < .1) {
            double factor = .4 + down * .2;
            body.vx *= factor;
            body.vz *= factor;
        }
    }

    /** HoneyBlock.entityInside: a body clinging to the side of a honey block slides down it slowly. */
    private void honey(int cellX, int cellY, int cellZ) {
        if (body.onGround() || body.y() > cellY + .9375 - 1e-7) return;
        double was = body.vy / HONEY_DRAG + GRAVITY;
        if (was >= -GRAVITY) return;
        // only a body clinging to the side slides: its centre sits past the block's inner shape
        double wide = .4375 + PlayerPhysics.WIDTH / 2;
        if (!edge(body.x(), cellX, wide) && !edge(body.z(), cellZ, wide)) return;
        if (was < SLIDE_START) {
            double factor = SLIDE_FALL / was;
            body.vx *= factor;
            body.vz *= factor;
        }
        body.vy = (SLIDE_FALL - GRAVITY) * HONEY_DRAG;
        body.resetFall();
    }

    private boolean edge(double at, int cell, double wide) {
        return Math.abs(cell + .5 - at) + 1e-7 > wide;
    }

    /** BubbleColumnBlock.entityInside: a column lifts or drags a body; at its top the push is stronger. */
    private void bubbles(int x, int y, int z) {
        boolean drag = "true".equals(body.world().propertyAt(x, y, z, "drag"));
        boolean top = body.world().openAt(x, y + 1, z);
        if (top) {
            body.vy = drag ? Math.max(-.9, body.vy - .03) : Math.min(1.8, body.vy + .1);
        } else {
            body.vy = drag ? Math.max(-.3, body.vy - .03) : Math.min(.7, body.vy + .06);
            body.resetFall(); // only inside the column: its surface keeps the fall
        }
    }

    /** The block id in the cell, "" where nothing is loaded (the tables are immutable and refuse null keys). */
    private String cell(int below) {
        String block = body.world().blockAt(floor(body.x()), floor(body.y()) - below, floor(body.z()));
        return block == null ? "" : block;
    }

    private String under() {
        String block = body.world().blockAt(floor(body.x()), floor(body.y() - BELOW), floor(body.z()));
        return block == null ? "" : block;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }
}
