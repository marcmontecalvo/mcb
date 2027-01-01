package com.vulpine.mcb.core.reach;

import static com.vulpine.mcb.core.reach.Box3.px;

import com.vulpine.mcb.core.world.BlockState;
import java.util.ArrayList;
import java.util.List;

/**
 * Vanilla 1.21 block shapes by block family, as {@code getCollisionShape} and {@code getShape}
 * answer them for an empty context. Families with facing, connections or growth live in
 * {@link PlantShapes}, {@link ConnectedShapes} and {@link AttachedShapes}; this class holds the
 * rest and the default: any block nobody lists is a full cube, the right answer for the
 * overwhelming majority of blocks (stone, planks, ores, glass, leaves, ...).
 *
 * <p>Approximated: double chests (one single-chest box), beds (one 9/16 box), hoppers and
 * anvils (boxes of the right extent, not every pixel), cauldrons (without the gaps between their feet).
 */
final class VanillaShapes {
    private static final Box3 CHEST = px(1, 0, 1, 15, 14, 15);
    private static final Box3 SCAFFOLD_PLATE = px(0, 0, 0, 16, 2, 16);
    // ScaffoldingBlock.SHAPE_STABLE: the top and four legs
    private static final List<Box3> SCAFFOLD_TOP_AND_LEGS = List.of(px(0, 14, 0, 16, 16, 16), px(0, 0, 0, 2, 16, 2),
            px(14, 0, 0, 16, 16, 2), px(0, 0, 14, 2, 16, 16), px(14, 0, 14, 16, 16, 16));

    private VanillaShapes() {}

    static Shape of(BlockState s) {
        String id = s.name().substring(s.name().indexOf(':') + 1);
        Shape found = PlantShapes.of(id, s);
        if (found == null) found = ConnectedShapes.of(id, s);
        if (found == null) found = AttachedShapes.of(id, s);
        if (found == null) found = blocks(id, s);
        return found != null ? found : Shape.FULL;
    }

    private static Shape blocks(String id, BlockState s) {
        if (id.endsWith("_slab")) return slab(s.property("type"));
        if (id.endsWith("_carpet")) return Shape.solid(px(0, 0, 0, 16, 1, 16));
        if (id.endsWith("_bed")) return Shape.solid(px(0, 0, 0, 16, 9, 16));
        if (id.endsWith("chest")) return Shape.solid(CHEST);
        if (id.startsWith("potted_")) return Shape.solid(px(5, 0, 5, 11, 6, 11));
        if (id.endsWith("candle_cake")) return Shape.solid(px(1, 0, 1, 15, 8, 15), px(7, 8, 7, 9, 14, 9));
        if (id.endsWith("candle")) return Shape.solid(candle(s));
        if (id.endsWith("pressure_plate")) return Shape.ghost(px(1, 0, 1, 15, "true".equals(s.property("powered")) ? 0.5 : 1, 15));
        if (id.endsWith("anvil")) return Shape.solid(anvil(s.property("facing")));
        if (id.endsWith("campfire") || id.equals("stonecutter")) return Shape.solid(px(0, 0, 0, 16, id.equals("stonecutter") ? 9 : 7, 16));
        return switch (id) {
            case "snow" -> snow(layers(s));
            case "scaffolding" -> scaffolding("true".equals(s.property("bottom")));
            case "bamboo" -> Shape.solid(px(6.5, 0, 6.5, 9.5, 16, 9.5));
            case "flower_pot" -> Shape.solid(px(5, 0, 5, 11, 6, 11));
            case "cake" -> Shape.solid(px(1 + 2 * bites(s), 0, 1, 15, 8, 15));
            case "lily_pad" -> Shape.solid(px(1, 0, 1, 15, 1.5, 15));
            case "cactus" -> new Shape(List.of(px(1, 0, 1, 15, 15, 15)), List.of(px(1, 0, 1, 15, 16, 15)));
            case "farmland", "dirt_path" -> Shape.solid(px(0, 0, 0, 16, 15, 16));
            case "soul_sand", "mud" -> new Shape(List.of(px(0, 0, 0, 16, 14, 16)), List.of(Box3.FULL));
            case "honey_block" -> Shape.solid(px(1, 0, 1, 15, 15, 15));
            case "hopper" -> hopper();
            case "composter" -> bowl(2);
            case "cauldron", "water_cauldron", "lava_cauldron", "powder_snow_cauldron" -> bowl(4);
            case "brewing_stand" -> Shape.solid(px(1, 0, 1, 15, 2, 15), px(7, 2, 7, 9, 14, 9));
            case "enchanting_table" -> Shape.solid(px(0, 0, 0, 16, 12, 16));
            case "repeater", "comparator" -> Shape.solid(px(0, 0, 0, 16, 2, 16));
            case "daylight_detector" -> Shape.solid(px(0, 0, 0, 16, 6, 16));
            case "rail", "powered_rail", "detector_rail", "activator_rail" -> rail(s.property("shape"));
            default -> null;
        };
    }

    private static Shape slab(String type) {
        if ("top".equals(type)) return Shape.solid(px(0, 8, 0, 16, 16, 16));
        if ("double".equals(type)) return Shape.FULL;
        return Shape.solid(px(0, 0, 0, 16, 8, 16));
    }

    private static int layers(BlockState s) {
        String v = s.property("layers");
        return v == null ? 1 : Math.max(1, Math.min(8, Integer.parseInt(v)));
    }

    /** SnowLayerBlock: collision is one layer lower than the outline, so one layer can be walked into. */
    private static Shape snow(int layers) {
        List<Box3> collision = layers == 1 ? List.of() : List.of(px(0, 0, 0, 16, (layers - 1) * 2, 16));
        return new Shape(collision, List.of(px(0, 0, 0, 16, layers * 2, 16)));
    }

    /**
     * ScaffoldingBlock.getShape for a body not holding scaffolding (reach adds the held case itself), and its
     * collision in the empty context, where isAbove answers true: what the sensor reports.
     */
    private static Shape scaffolding(boolean bottom) {
        var outline = new ArrayList<>(SCAFFOLD_TOP_AND_LEGS);
        if (bottom) outline.add(SCAFFOLD_PLATE);
        return new Shape(SCAFFOLD_TOP_AND_LEGS, List.copyOf(outline));
    }

    private static int bites(BlockState s) {
        String v = s.property("bites");
        return v == null ? 0 : Math.min(6, Integer.parseInt(v));
    }

    private static List<Box3> candle(BlockState s) {
        String n = s.property("candles");
        return List.of(switch (n == null ? "1" : n) {
            case "2" -> px(5, 0, 6, 11, 6, 9);
            case "3" -> px(5, 0, 6, 10, 6, 11);
            case "4" -> px(5, 0, 5, 11, 6, 10);
            default -> px(7, 0, 7, 9, 6, 9);
        });
    }

    /** Base, waist, neck and a head as long as the cell, along the axis the anvil is not facing. */
    private static List<Box3> anvil(String facing) {
        boolean headAlongZ = "east".equals(facing) || "west".equals(facing);
        return List.of(px(2, 0, 2, 14, 4, 14), px(3, 4, 4, 13, 5, 12), px(4, 5, 6, 12, 10, 10),
                headAlongZ ? px(3, 10, 0, 13, 16, 16) : px(0, 10, 3, 16, 16, 13));
    }

    /** A rim two sixteenths wide round a hollow with its floor {@code floor} sixteenths up, however full it is. */
    private static Shape bowl(double floor) {
        return Shape.solid(px(0, 0, 0, 16, floor, 16), px(0, floor, 0, 2, 16, 16), px(14, floor, 0, 16, 16, 16),
                px(2, floor, 0, 14, 16, 2), px(2, floor, 14, 14, 16, 16));
    }

    private static Shape hopper() {
        var funnel = px(4, 4, 4, 12, 10, 12);
        var spout = px(6, 0, 6, 10, 4, 10);
        var bowl = List.of(px(0, 10, 0, 16, 11, 16), px(0, 11, 0, 2, 16, 16), px(14, 11, 0, 16, 16, 16),
                px(2, 11, 0, 14, 16, 2), px(2, 11, 14, 14, 16, 16), funnel, spout);
        return new Shape(bowl, List.of(px(0, 10, 0, 16, 16, 16), funnel, spout));
    }

    /** Rails lie flat (2/16) and an ascending one reaches half the cell; nothing collides. */
    private static Shape rail(String shape) {
        return Shape.ghost(px(0, 0, 0, 16, shape != null && shape.startsWith("ascending") ? 8 : 2, 16));
    }
}
