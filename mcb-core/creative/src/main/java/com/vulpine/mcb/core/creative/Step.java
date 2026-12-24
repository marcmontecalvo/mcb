package com.vulpine.mcb.core.creative;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.tend.Dials;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The one thing to do next to a cell. {@code what} is the state to place, the item to use (null for
 * a bare hand) or why it is impossible. A {@code FILL} is for {@link Fittings}, which
 * puts something into, onto or beside the block that stands.
 */
public record Step(Kind kind, String what) {
    public enum Kind { DONE, PLACE, BREAK, USE, FILL, WAIT, IMPOSSIBLE }

    static final String WATER = "minecraft:water", LAVA = "minecraft:lava";
    private static final String WATER_BUCKET = "minecraft:water_bucket", LAVA_BUCKET = "minecraft:lava_bucket";
    private static final String DIRT = "minecraft:dirt";
    private static final String POT = "minecraft:flower_pot";
    private static final String POTTED = "minecraft:potted_";
    /** Grown from the short plant, but a creative body has the whole plant as an item. */
    private static final Set<String> TALL = Set.of("minecraft:tall_grass", "minecraft:large_fern");
    private static final String CAULDRON = "minecraft:cauldron";
    private static final Map<String, String> CAULDRONS = Map.of("minecraft:water_cauldron", WATER_BUCKET, "minecraft:lava_cauldron", LAVA_BUCKET,
            "minecraft:powder_snow_cauldron", "minecraft:powder_snow_bucket");
    private static final Set<String> IN_WATER = Set.of("minecraft:kelp", "minecraft:kelp_plant", "minecraft:seagrass", "minecraft:tall_seagrass");

    public static Step next(String want, String have, BlockTable blocks) {
        if (BlockMatch.matches(want, have)) return new Step(Kind.DONE, null);
        if (Dials.moving(have)) return new Step(Kind.WAIT, null);
        boolean free = blocks.replaceable(have);
        if (blocks.liquid(want)) return poured(want, free);
        // The block is right and only its water is missing.
        if (BlockMatch.dry(want, have)) return new Step(Kind.USE, WATER_BUCKET);
        if (BlockState.isAir(want)) {
            // Lava cannot be broken: a block takes its place, and that is broken next.
            return blocks.liquid(have) ? new Step(Kind.PLACE, DIRT) : new Step(Kind.BREAK, null);
        }
        BlockState wanted = BlockState.parse(want);
        BlockState there = BlockState.parse(have);
        String name = wanted.name();
        if (inWater(wanted) && blocks.fluid(have) != BlockTable.Fluid.WATER) return poured(WATER, free);
        Tend.Next tended = TALL.contains(name) ? null : Tend.next(want, have, free);
        if (tended != null) return of(tended, wanted.property("waterlogged") != null);
        if (name.startsWith(POTTED)) return onto(free, POT, there, "minecraft:" + plant(name.substring(POTTED.length())));
        String bucket = CAULDRONS.get(name);
        if (bucket != null) {
            return "3".equals(wanted.properties().getOrDefault("level", "3")) ? onto(free, CAULDRON, there, bucket)
                    : new Step(Kind.IMPOSSIBLE, "cauldron_part_full");
        }
        if (name.equals("minecraft:dirt_path")) return onto(free, DIRT, there, "minecraft:diamond_shovel");
        if (name.equals("minecraft:farmland")) return onto(free, DIRT, there, "minecraft:diamond_hoe");
        if (main(new Cell(0, 0, 0), want).isPresent()) return new Step(free ? Kind.WAIT : Kind.BREAK, null);
        if (!free) {
            Optional<String> turn = Dials.turn(wanted, there);
            if (turn.isPresent() && BlockMatch.dry(Dials.fresh(want), Dials.fresh(have))) {
                return new Step(Kind.USE, turn.get().isEmpty() ? null : turn.get());
            }
        }
        String open = wanted.property("open");
        if (open != null) {
            if (free) return new Step(Kind.PLACE, Dials.fresh(wanted.with("open", "false").toString()));
            String now = there.property("open");
            if (now != null && !now.equals(open) && BlockMatch.dry(wanted.with("open", now).toString(), have)) {
                return name.startsWith("minecraft:iron_") ? new Step(Kind.IMPOSSIBLE, "cannot_open_by_hand")
                        : new Step(Kind.USE, null);
            }
        }
        if (name.endsWith("_slab") && "double".equals(wanted.property("type"))) {
            if (free) return new Step(Kind.PLACE, wanted.with("type", "bottom").toString());
            if (there.name().equals(name)) return new Step(Kind.PLACE, want);
        }
        return free ? new Step(Kind.PLACE, Dials.fresh(want)) : new Step(Kind.BREAK, null);
    }

    /** A lever is only thrown when all else is done: what it drives would run half built. */
    static boolean throwsLever(Step step, String want) {
        return step.kind() == Kind.USE && step.what() == null && BlockState.name(want).equals("minecraft:lever");
    }

    /** Only a source is poured: what flows from it comes by itself, once nothing is in its way. */
    private static Step poured(String want, boolean free) {
        return free ? new Step(Kind.USE, BlockState.name(want).equals(LAVA) ? LAVA_BUCKET : WATER_BUCKET) : new Step(Kind.BREAK, null);
    }

    /** It goes into water that is there already: a water plant, and live coral, which dies in the dry. */
    private static boolean inWater(BlockState wanted) {
        String name = wanted.name();
        return IN_WATER.contains(name) || name.contains("_coral") && !name.contains("dead_") && "true".equals(wanted.property("waterlogged"));
    }

    /** A block that is put down dry and holds water afterwards. */
    static boolean stands(String want) {
        BlockState wanted = BlockState.parse(want);
        return "true".equals(wanted.property("waterlogged")) && !inWater(wanted);
    }

    /** A bucket is emptied: into the open cell, or into the block that stands there. */
    boolean pours() {
        return kind == Kind.USE && (WATER_BUCKET.equals(what) || LAVA_BUCKET.equals(what));
    }

    /** Earth is turned with a hoe or shovel, which the game only does under open air. */
    boolean tills() {
        return kind == Kind.USE && what != null && (what.endsWith("_hoe") || what.endsWith("_shovel"));
    }

    /** The state this step puts into an open cell. */
    String puts() {
        return !pours() ? what : (LAVA_BUCKET.equals(what) ? LAVA : WATER) + "[level=0]";
    }

    private static Step of(Tend.Next next, boolean holdsWater) {
        return switch (next.act()) {
            case DONE -> new Step(Kind.DONE, null);
            case PUT -> new Step(Kind.PLACE, holdsWater ? BlockState.parse(next.what()).with("waterlogged", "false").toString() : next.what());
            case USE -> new Step(Kind.USE, next.what().equals(Tend.SHOVEL) ? "minecraft:diamond_shovel" : next.what());
            case WAIT -> new Step(Kind.WAIT, null);
            case WRONG -> new Step(Kind.BREAK, null);
        };
    }

    /** A light is struck on what stands beside the cell, which is open: there is no block in it to use. */
    static boolean strikes(Step step, String have) {
        return step.kind() == Kind.USE && Tend.FLINT.equals(step.what()) && BlockState.isAir(have);
    }

    /** A block made by using an item on a plainer one. */
    private static Step onto(boolean free, String base, BlockState there, String item) {
        if (free) return new Step(Kind.PLACE, base);
        boolean ready = there.name().equals(base) || base.equals(DIRT) && there.name().equals("minecraft:grass_block");
        return ready ? new Step(Kind.USE, item) : new Step(Kind.BREAK, null);
    }

    private static String plant(String potted) {
        return potted.endsWith("azalea_bush") ? potted.substring(0, potted.length() - "_bush".length()) : potted;
    }

    /** For the half of a door, bed or tall plant that comes by itself: the cell of the half that is placed. */
    public static Optional<Cell> main(Cell at, String want) {
        BlockState wanted = BlockState.parse(want);
        if ("upper".equals(wanted.property("half"))) return Optional.of(Face.DOWN.step(at));
        if (wanted.name().endsWith("_bed") && "head".equals(wanted.property("part")))
            return Optional.of(Face.of(wanted.property("facing")).opposite().step(at));
        return Optional.empty();
    }

    /** The cell the other half of {@code want} takes up when it is placed at {@code at}. */
    static Optional<Cell> other(Cell at, String want) {
        BlockState wanted = BlockState.parse(want);
        if ("lower".equals(wanted.property("half"))) return Optional.of(Face.UP.step(at));
        if (wanted.name().endsWith("_bed") && "foot".equals(wanted.property("part")))
            return Optional.of(Face.of(wanted.property("facing")).step(at));
        return Optional.empty();
    }
}
