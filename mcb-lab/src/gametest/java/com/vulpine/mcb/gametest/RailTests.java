package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.tend.RailBed;
import com.vulpine.mcb.core.tend.Rails;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/** What mcb-core knows of rails ({@link RailBed}, {@link Rails}) against the game's own. */
public final class RailTests {
    private static final String STONE = "minecraft:stone", AIR = "minecraft:air";
    private static final List<String> KINDS = List.of("rail", "rail", "powered_rail", "detector_rail", "activator_rail");

    private static String shape(Yard yard, Cell c) {
        return BlockState.property(yard.state(c), "shape");
    }

    /** Rails strewn about on two levels, laid in any order, some of them taken out again: each lies in the game as it does in the model. */
    @GameTest(structure = "mcb-gametest:yard")
    public void railsTurnAsInTheModel(GameTestHelper game) {
        Yard yard = new Yard(game);
        int looked = 0;
        for (int patch = 0; patch < 64; patch++) {
            Random chance = new Random(patch);
            RailBed bed = new RailBed();
            Cell corner = new Cell(patch % 8 * 8, 1, patch / 8 * 8);
            List<Cell> all = new ArrayList<>();
            for (int x = 0; x < 6; x++) for (int z = 0; z < 6; z++) {
                int high = chance.nextInt(4) == 0 ? 1 : 0;
                for (int y = 0; y <= high; y++) yard.put(corner.offset(x, y, z), STONE);
                if (chance.nextInt(10) < 7) all.add(corner.offset(x, high + 1, z));
            }
            Collections.shuffle(all, chance);
            StringBuilder told = new StringBuilder();
            for (Cell c : all) {
                String state = "minecraft:" + KINDS.get(chance.nextInt(KINDS.size())), hand = chance.nextBoolean() ? "north_south" : "east_west";
                yard.put(c, state + "[shape=" + hand + "]");
                bed.lay(c, state, hand);
                told.append(' ').append(c.text()).append(state.substring(9)).append(hand);
                Cell out = all.get(chance.nextInt(all.size()));
                if (chance.nextInt(5) == 0 && bed.shape(out) != null) {
                    yard.put(out, AIR);
                    bed.lift(out);
                    told.append(" -").append(out.text());
                }
                for (Cell one : all) {
                    if (bed.shape(one) == null) continue;
                    looked++;
                    if (!bed.shape(one).equals(shape(yard, one))) game.fail("patch " + patch + ": " + one.text() + " is " + yard.state(one) + " and not " + bed.shape(one) + " after" + told);
                }
            }
        }
        System.out.println("RAILS looked at " + looked);
        game.succeed();
    }

    /** Lays the rails of a drawing, on stone, in the order that {@link Rails} gives and with its helpers; those come out as drawn. */
    private static void lays(GameTestHelper game, String name, Map<Cell, String> plan, int never) {
        Yard yard = new Yard(game);
        Rails rails = new Rails(plan, yard);
        for (Cell c : rails.order()) {
            yard.put(c.offset(0, -1, 0), STONE);
            String shape = BlockState.property(plan.get(c), "shape");
            if (shape.startsWith("ascending")) yard.put(RailsAt.up(c, shape), STONE);
        }
        for (Cell c : rails.order()) {
            for (Cell top : rails.tops()) if (rails.helper(top) != null) yard.put(top, rails.helper(top));
            if (rails.early(c)) game.fail(name + ": " + c.text() + " is not to be laid yet");
            String shape = BlockState.property(plan.get(c), "shape"), state = BlockState.name(plan.get(c));
            yard.put(c, state + "[shape=" + (shape.equals("east_west") ? "east_west" : "north_south") + "]");
            for (Cell top : rails.tops()) if (rails.helped(top).equals(c)) yard.put(top, plan.getOrDefault(top, AIR).contains("chest") ? "minecraft:chest" : AIR);
        }
        System.out.println("RAILS " + name + ": " + rails.order().size() + " rails, never " + rails.never() + ", bent " + rails.bent());
        if (rails.bent().size() > never || rails.never().size() != never) game.fail(name + ": " + rails.bent() + " lie wrong, never " + rails.never());
        if (!rails.wrong().isEmpty()) game.fail(name + ": still wrong " + rails.wrong());
        game.succeed();
    }

    private static final class RailsAt {
        /** What a slope leans on. */
        static Cell up(Cell c, String shape) {
            return switch (shape) {
                case "ascending_north" -> c.offset(0, 0, -1);
                case "ascending_south" -> c.offset(0, 0, 1);
                case "ascending_west" -> c.offset(-1, 0, 0);
                default -> c.offset(1, 0, 0);
            };
        }
    }

    private static Map<Cell, String> drawn(String name) {
        try (InputStream in = RailTests.class.getResourceAsStream("/machines/" + name + ".build.json")) {
            return new LinkedHashMap<>(Template.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8), new Cell(3, 1, 3)).cells());
        } catch (IOException e) {
            throw new IllegalStateException(name, e);
        }
    }

    @GameTest(structure = "mcb-gametest:yard")
    public void railsOfTheCartLine(GameTestHelper game) {
        lays(game, "cart_line", drawn("cart_line"), 0);
    }

    /** With the two rails that were drawn wrong put right. One beside them is drawn as if it climbed across to the other track, which no rail does when it is laid. */
    @GameTest(structure = "mcb-gametest:yard")
    public void railsOfTheGiantBase(GameTestHelper game) {
        Map<Cell, String> plan = drawn("base_carts");
        plan.put(new Cell(20, 5, 9), "minecraft:powered_rail[powered=true,shape=north_south,waterlogged=false]");
        plan.put(new Cell(20, 5, 36), "minecraft:detector_rail[powered=true,shape=ascending_north,waterlogged=false]");
        lays(game, "base_carts", plan, 1);
    }
}
