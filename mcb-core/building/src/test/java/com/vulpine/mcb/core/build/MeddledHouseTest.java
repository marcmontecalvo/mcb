package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.sim.Simulation;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The large house while blocks of it go missing, turn into cobblestone and appear where air belongs, as the lab's
 * {@code run-build.py --disturb} does it live: every block is right in the end, whoever stands where.
 */
class MeddledHouseTest {
    private static final int EVERY = 160, EDITS = 40;

    static IntStream seeds() {
        String asked = System.getProperty("meddled.seeds");
        // in the tenth a body on a tower has its head where the one with the last chain has to stand
        return asked == null ? IntStream.of(1, 10) : Arrays.stream(asked.split(",")).mapToInt(Integer::parseInt);
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void everyBlockIsRightInTheEnd(int seed) {
        Random random = new Random(seed);
        List<String> edits = new ArrayList<>();
        PhaseRun.Out o = PhaseRun.run(PhaseRun.Setup.of(PhaseRun.What.BUILD, 4), (sim, job) -> {
            if (sim.tick() % EVERY != 0 || edits.size() >= EDITS || job.status().terminal()) return;
            if (job.board().count(Verdict.OK) > job.board().template().cells().size() - 120) return;
            meddle(random, sim, job, edits);
        });
        List<String> left = new ArrayList<>();
        for (Map.Entry<Cell, String> e : o.job().board().template().cells().entrySet()) {
            Verdict v = o.job().board().verdict(e.getKey());
            if (v != Verdict.OK) left.add(e.getKey().text() + " " + v + " " + e.getValue() + " is " + o.job().board().world().state(e.getKey()));
        }
        assertEquals(List.of(), left, () -> "after " + edits + " in " + o.length() + " ticks: " + o.job().snapshot());
    }

    /** One edit away from every body: a right block gone, a right one replaced, or cobblestone in the air, in turns. */
    private static void meddle(Random random, Simulation sim, BuildJob job, List<String> edits) {
        List<Cell> cells = new ArrayList<>(job.board().template().cells().keySet());
        int kind = edits.size() % 3;
        for (int tries = 0; tries < 400; tries++) {
            Cell c = cells.get(random.nextInt(cells.size()));
            String wanted = job.board().template().cells().get(c), there = sim.world().state(c);
            boolean air = BlockState.isAir(wanted);
            if (kind == 2 ? !air || !BlockState.isAir(there) : air || !wanted.equals(there) || !plain(wanted)) continue;
            if (sim.bodies().stream().anyMatch(b -> Math.abs(b.feet().x() - c.x()) <= 2 && Math.abs(b.feet().z() - c.z()) <= 2 && Math.abs(b.feet().y() - c.y()) <= 3)) continue;
            sim.world().set(c, kind == 0 ? "minecraft:air" : "minecraft:cobblestone");
            // the block goes to one of them, as the chests have none to spare
            if (kind != 2) sim.bodies().iterator().next().items().add(States.parse(wanted).name(), 1);
            edits.add(c.text() + (kind == 0 ? " gone" : kind == 1 ? " wrong" : " in the way"));
            return;
        }
    }

    /** The commonest whole blocks of the house, which the chests have more of. */
    private static boolean plain(String state) {
        return List.of("oak_planks", "birch_planks", "stone_bricks").contains(States.parse(state).name().replace("minecraft:", ""));
    }
}
