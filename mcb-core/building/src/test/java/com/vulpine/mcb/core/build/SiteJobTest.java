package com.vulpine.mcb.core.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.build.site.SiteRules;
import com.vulpine.mcb.core.build.testing.BuildRig;
import com.vulpine.mcb.core.build.testing.SimBuild;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.sim.SimWorld;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The site phase end to end in the simulator, on a 3x3 plank floor over stone ground (site x,z -1..3). */
class SiteJobTest {
    @Test
    void aWorkerMovesOutOfTheLastFillAndFindsFillerInAnUnopenedChest() {
        SimWorld world = new SimWorld();
        world.fill(Box.of(new Cell(-8, 63, -8), new Cell(8, 64, 8)), "minecraft:stone");
        Cell hole = new Cell(0, 64, 0);
        world.set(hole, "minecraft:air");
        Cell chest = new Cell(-4, 65, -3);
        world.putContainer(chest, "minecraft:barrel", Map.of("minecraft:dirt", 4));
        SimBuild build = new SimBuild(world, BuildRig.template(Map.of(new Cell(0, 65, 0), "minecraft:oak_planks")),
            BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of(chest));
        build.add("blocking", hole, Map.of());
        build.add("helper", new Cell(3, 65, 1), Map.of());
        build.start();

        build.run(1000);

        assertEquals("until_site", build.job.snapshot().get("stop"), String.valueOf(build.job.snapshot()));
        assertEquals("minecraft:dirt", world.state(hole));
    }
    static final String LOG = "minecraft:oak_log[axis=y]";
    static final String LEAVES = "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false]";
    static final Map<String, Integer> KIT = Map.of("minecraft:iron_axe", 1, "minecraft:iron_shovel", 1,
        "minecraft:iron_pickaxe", 1, "minecraft:dirt", 8);

    record Edit(Cell cell, String was, String now) {}

    record Run(SimBuild build, List<Edit> edits) {
        BuildJob job() {
            return build.job;
        }

        List<Edit> editsOf(Cell c) {
            return edits.stream().filter(e -> e.cell().equals(c)).toList();
        }

        int indexOf(Cell c) {
            for (int i = 0; i < edits.size(); i++) if (edits.get(i).cell().equals(c)) return i;
            return -1;
        }
    }

    static SimWorld ground() {
        SimWorld w = new SimWorld();
        w.fill(Box.of(new Cell(-12, 50, -12), new Cell(16, 64, 16)), "minecraft:stone");
        return w;
    }

    static void tree(SimWorld w, int x, int z) {
        for (int y = 65; y <= 68; y++) w.set(new Cell(x, y, z), LOG);
        w.set(new Cell(x, 69, z), LEAVES);
        w.set(new Cell(x + 1, 66, z), LEAVES);
        w.set(new Cell(x - 1, 66, z), LEAVES);
    }

    static Run run(SimWorld w, List<Cell> bodies, long maxTicks) {
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        List<Edit> edits = new ArrayList<>();
        w.listen((c, was, now) -> edits.add(new Edit(c, was, now)));
        for (int i = 0; i < bodies.size(); i++) b.add("b" + i, bodies.get(i), KIT);
        b.start();
        b.run(maxTicks);
        return new Run(b, edits);
    }

    @Test
    void twoBodiesClearTwoTreesFillAHoleAndTheSiteIsReady() {
        SimWorld w = ground();
        tree(w, -1, -1);
        tree(w, 3, 3);
        w.set(new Cell(1, 64, 3), "minecraft:air");
        Run r = run(w, List.of(new Cell(-3, 65, -3), new Cell(5, 65, 5)), 3000);
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("until_site", r.job().snapshot().get("stop"));
        assertTrue(r.job().milestones().containsKey("site_ready"));
        for (Cell c : List.of(new Cell(-1, 65, -1), new Cell(-1, 68, -1), new Cell(3, 65, 3), new Cell(3, 68, 3))) {
            assertEquals("minecraft:air", w.state(c), c.text());
        }
        assertEquals("minecraft:dirt", w.state(new Cell(1, 64, 3)));
    }

    @Test
    void noCellIsEditedTwiceAndNoEditFails() {
        SimWorld w = ground();
        tree(w, -1, -1);
        tree(w, 3, 3);
        w.set(new Cell(1, 64, 3), "minecraft:air");
        Run r = run(w, List.of(new Cell(-3, 65, -3), new Cell(5, 65, 5)), 3000);
        Map<Cell, Integer> counts = new LinkedHashMap<>();
        for (Edit e : r.edits()) counts.merge(e.cell(), 1, Integer::sum);
        counts.forEach((c, n) -> assertEquals(1, n, c.text() + " edited " + n + " times"));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) r.job().snapshot().get("bodies");
        bodies.forEach((id, s) -> assertTrue(((Map<?, ?>) s.get("failed")).isEmpty(), id + " " + s));
        assertTrue(bodies.values().stream().allMatch(s -> (int) s.get("broken") > 0), "both bodies cut: " + bodies);
    }

    @Test
    void treesGoFirstAndEachIsFelledWhole() {
        SimWorld w = ground();
        tree(w, -1, -1);
        tree(w, 3, 3);
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 65, 3), LEAVES);
        Run r = run(w, List.of(new Cell(-3, 65, 0)), 3000);
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        int lastLog = -1, firstOther = Integer.MAX_VALUE;
        for (int i = 0; i < r.edits().size(); i++) {
            String was = r.edits().get(i).was();
            if (was != null && was.contains("_log")) lastLog = i;
            else if (was == null || !was.contains("_leaves")) firstOther = Math.min(firstOther, i); // a leaf that hides a log is the feller's
        }
        assertTrue(lastLog < firstOther, "every log before any cut or fill: " + r.edits());
        // one tree is finished before the other is started
        int a = r.indexOf(new Cell(-1, 68, -1)), b = r.indexOf(new Cell(3, 65, 3));
        boolean aFirst = a < b;
        Cell[] first = aFirst ? new Cell[] {new Cell(-1, 65, -1), new Cell(-1, 68, -1)} : new Cell[] {new Cell(3, 65, 3), new Cell(3, 68, 3)};
        Cell[] second = aFirst ? new Cell[] {new Cell(3, 65, 3), new Cell(3, 68, 3)} : new Cell[] {new Cell(-1, 65, -1), new Cell(-1, 68, -1)};
        assertTrue(r.indexOf(first[1]) < r.indexOf(second[0]), "one tree whole before the next: " + r.edits());
    }

    /** One body, one tree: each body's logs are one tree's, all of them. */
    @Test
    void eachBodyFellsATreeOfItsOwn() {
        SimWorld w = ground();
        tree(w, -1, -1);
        tree(w, 3, 3);
        Map<Cell, String> by = new LinkedHashMap<>();
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, -3), KIT);
        b.add("b1", new Cell(5, 65, 5), KIT);
        b.start();
        b.run(job -> {
            b.rig.claims.ofKind(ClaimKey.TREE, b.job.now()).forEach((k, who) -> by.put(Cell.parse(k.value()), who));
            return false;
        }, 3000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals(Map.of(new Cell(-1, 65, -1), "b0", new Cell(3, 65, 3), "b1"), by);
        for (int y = 65; y <= 68; y++) assertEquals("minecraft:air", w.state(new Cell(3, y, 3)));
        assertEquals(0, b.rig.claims.ofKind(ClaimKey.TREE, b.job.now()).size());
    }

    /** The body that cannot get to a tree leaves it to one that can, log by log through the pool or whole. */
    @Test
    void aTreeOneBodyCannotGetToIsAnothers() {
        SimWorld w = ground();
        tree(w, 3, 3);
        w.fill(Box.of(new Cell(-8, 50, -12), new Cell(-6, 64, 16)), "minecraft:air"); // b0 is cut off from the site
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-10, 65, 1), KIT);
        b.add("b1", new Cell(8, 65, 12), KIT);
        b.start();
        b.run(3000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (int y = 65; y <= 68; y++) assertEquals("minecraft:air", w.state(new Cell(3, y, 3)));
    }

    @Test
    void aDeepHoleIsFilledLowestCellFirst() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(1, 63, 3), "minecraft:air");
        Run r = run(w, List.of(new Cell(-3, 65, 3)), 2000);
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        assertTrue(r.indexOf(new Cell(1, 63, 3)) < r.indexOf(new Cell(1, 64, 3)), r.edits().toString());
    }

    /** Run 20261206T211308640465Z: tulips in two margin holes left the site blocked with nothing placed. */
    @Test
    void aFlowerInAHoleIsPickedAndTheHoleFilled() {
        SimWorld w = ground();
        w.set(new Cell(-1, 64, 3), "minecraft:orange_tulip");
        w.set(new Cell(-1, 64, 2), "minecraft:orange_tulip");
        Run r = run(w, List.of(new Cell(-3, 65, 3)), 2000);
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("minecraft:dirt", w.state(new Cell(-1, 64, 3)));
        assertEquals("minecraft:dirt", w.state(new Cell(-1, 64, 2)));
    }

    /**
     * Run 20261206T234246389807Z: the last cut of the site was a seagrass on a pond's floor that only a body wading in
     * the pond could reach, and the job kept every below-ground fill cell from being a stand (a body in a dry hole two
     * deep cannot climb out). In water it swims out, so it wades in, pulls the plant and the pond is filled.
     * The pond sits a step below a dug band, as the live site's west half did: water 3 deep in the middle (the
     * seagrass on its floor, out of reach from the band), 1 deep round it.
     */
    @Test
    void aPondPlantOnlyAWadingBodyReachesIsPulledAndThePondFilled() {
        SimWorld w = ground();
        for (int x = 1; x <= 9; x++) {
            for (int z = 1; z <= 9; z++) {
                w.set(new Cell(x, 64, z), "minecraft:air");
                boolean pond = x >= 2 && x <= 8 && z >= 2 && z <= 8, deep = x >= 3 && x <= 7 && z >= 3 && z <= 7;
                if (pond) w.set(new Cell(x, 63, z), "minecraft:water");
                if (deep) for (int y = 61; y <= 62; y++) w.set(new Cell(x, y, z), "minecraft:water");
            }
        }
        Cell plant = new Cell(5, 61, 5);
        w.set(plant, "minecraft:seagrass");
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 10; x++) for (int z = 0; z <= 10; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-2, 65, 5), Map.of("minecraft:iron_shovel", 1, "minecraft:dirt", 256));
        b.start();
        b.run(30_000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:dirt", w.state(plant));
    }

    @Test
    void withNoDirtAMoundOutsideTheSiteIsCutAndUsedAsFill() {
        SimWorld w = ground();
        w.set(new Cell(1, 64, 3), "minecraft:air");
        w.set(new Cell(2, 64, 3), "minecraft:air");
        for (int x = 8; x <= 9; x++) w.set(new Cell(x, 65, 5), "minecraft:dirt");
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 3), Map.of("minecraft:iron_shovel", 1));
        b.start();
        b.run(3000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:dirt", w.state(new Cell(1, 64, 3)));
        assertEquals("minecraft:dirt", w.state(new Cell(2, 64, 3)));
        assertEquals("minecraft:air", w.state(new Cell(8, 65, 5)));
    }

    @Test
    void aCellNoBodyCanReachEndsTheSiteBlocked() {
        SimWorld w = ground();
        w.set(new Cell(3, 65, 3), "minecraft:stone");
        for (int[] d : new int[][] {{-1, 0, 0}, {0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {0, 1, 0}}) {
            w.set(new Cell(3 + d[0], 65 + d[1], 3 + d[2]), "minecraft:bedrock");
        }
        Run r = run(w, List.of(new Cell(-3, 65, 3)), 1500);
        assertEquals(JobStatus.FAILED, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("site_blocked", r.job().snapshot().get("stop"));
        assertTrue(r.job().milestones().isEmpty());
        assertTrue((int) r.job().snapshot().get("site_blocked_count") > 0, "the snapshot says which cells");
        assertTrue(String.valueOf(r.job().snapshot().get("site_blocked")).contains("reason="), String.valueOf(r.job().snapshot()));
    }

    private static final String OBSIDIAN = "minecraft:obsidian";
    private static final String DIAMOND_PICKAXE = "minecraft:diamond_pickaxe";

    private static SimBuild obsidianSite(SimWorld w, List<Cell> chests, Map<String, Integer> kit) {
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), chests);
        b.add("b0", new Cell(-3, 65, 1), kit);
        return b.start();
    }

    /** A player with no diamond pickaxe goes and gets the one in the chest, then breaks the obsidian. */
    @Test
    void aSiteBreakThatNeedsAToolGetsTheToolThenBreaksIt() {
        SimWorld w = ground();
        Cell obsidian = new Cell(1, 65, 1);
        w.set(obsidian, OBSIDIAN);
        Cell chest = new Cell(-4, 65, -3);
        w.putContainer(chest, "minecraft:barrel", Map.of(DIAMOND_PICKAXE, 1));
        SimBuild b = obsidianSite(w, List.of(chest), Map.of());
        b.run(4000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(obsidian));
    }

    /** A teammate that carries the pickaxe breaks it; the one without never tries (no wrong_tool failure). */
    @Test
    void aSiteBreakThatNeedsAToolIsLeftToTheBodyThatCarriesIt() {
        SimWorld w = ground();
        Cell obsidian = new Cell(1, 65, 1);
        w.set(obsidian, OBSIDIAN);
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("bare", new Cell(-3, 65, 1), Map.of());
        b.add("miner", new Cell(5, 65, 1), Map.of(DIAMOND_PICKAXE, 1));
        b.start();
        b.run(4000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(obsidian));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) b.job.snapshot().get("bodies");
        assertTrue(((Map<?, ?>) bodies.get("bare").get("failed")).isEmpty(), String.valueOf(bodies));
    }

    /** Nobody carries a pickaxe that harvests it and none can be had: the site ends blocked and says what is missing. */
    @Test
    void aSiteBreakNoBodyCanGetTheToolForEndsTheSiteBlockedWithTheReason() {
        SimWorld w = ground();
        Cell obsidian = new Cell(1, 65, 1);
        w.set(obsidian, OBSIDIAN);
        SimBuild b = obsidianSite(w, List.of(), Map.of("minecraft:iron_pickaxe", 1));
        b.run(1500);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("site_blocked", b.job.snapshot().get("stop"));
        assertTrue(b.job.now() < 1000, "ended within bounded ticks: " + b.job.now());
        String blocked = String.valueOf(b.job.snapshot().get("site_blocked"));
        assertTrue(blocked.contains(obsidian.text()) && blocked.contains(DIAMOND_PICKAXE), blocked);
        assertEquals("minecraft:obsidian", w.state(obsidian));
    }

    /** What keeps a body from a cell can be far from it: the cell is looked at again before the site is given up. */
    @Test
    void aCellSetAsideIsRaisedAgainWhenTheWorldChangedFarFromIt() {
        SimWorld w = ground();
        Cell target = new Cell(3, 65, 3);
        w.set(target, "minecraft:stone");
        w.fill(Box.of(new Cell(-5, 50, -12), new Cell(-3, 64, 16)), "minecraft:air"); // a chasm between the body and the site
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-7, 65, 1), KIT);
        b.start();
        b.run(30);
        assertTrue(b.job.snapshot().get("deferred").toString().contains("no_stance"), String.valueOf(b.job.snapshot()));
        for (int x = -5; x <= -3; x++) w.set(new Cell(x, 64, 1), "minecraft:stone"); // somebody bridges it
        b.run(1000);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(target));
    }

    /** A fill nothing can reach (capped by bedrock, shut in by stone) is set aside; the other hole is still filled. */
    @Test
    void aFillCellABodyStallsOnIsSetAsideAndTheRestIsFilled() {
        SimWorld w = ground();
        Cell shut = new Cell(3, 64, 3), open = new Cell(-1, 64, 1);
        w.set(shut, "minecraft:air");
        w.set(new Cell(3, 65, 3), "minecraft:bedrock");
        w.set(open, "minecraft:air");
        Run r = run(w, List.of(new Cell(-3, 65, 1)), 1500);
        assertEquals(JobStatus.FAILED, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("site_blocked", r.job().snapshot().get("stop"));
        assertEquals("minecraft:dirt", w.state(open), "the rest of the site is filled");
        assertEquals("minecraft:air", w.state(shut), "the cell it stalled on is left");
        assertTrue(String.valueOf(r.job().snapshot().get("site_blocked")).contains(shut.text()), String.valueOf(r.job().snapshot()));
    }

    /** A chest in the margin is somebody's: nobody breaks it and the site ends blocked, naming it as protected. */
    @Test
    void aProtectedChestInTheMarginEndsTheSiteBlocked() {
        SimWorld w = ground();
        Cell chest = new Cell(3, 65, 3);
        w.putContainer(chest, "minecraft:chest", Map.of("minecraft:cobblestone", 3));
        Run r = run(w, List.of(new Cell(-3, 65, 1)), 1500);
        assertEquals(JobStatus.FAILED, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("site_blocked", r.job().snapshot().get("stop"));
        assertTrue(String.valueOf(r.job().snapshot().get("site_blocked")).contains("protected"), String.valueOf(r.job().snapshot()));
        assertTrue(w.state(chest).startsWith("minecraft:chest"), "the chest stands");
        assertTrue(r.edits().isEmpty(), "nothing was edited: " + r.edits());
    }

    /** What must not be touched is found before a tree is cut, and told with what it is and where. */
    @Test
    void whatIsInTheWayStopsTheJobBeforeAnyWork() {
        SimWorld w = ground();
        tree(w, -1, -1);
        w.set(new Cell(1, 64, 3), "minecraft:air");
        Cell margin = new Cell(3, 65, 3), house = new Cell(1, 65, 1);
        w.putContainer(margin, "minecraft:chest", Map.of());
        w.putContainer(house, "minecraft:barrel", Map.of("minecraft:dirt", 1));
        Run r = run(w, List.of(new Cell(-3, 65, -3)), 5);
        assertEquals(JobStatus.FAILED, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("site_blocked", r.job().snapshot().get("stop"));
        assertEquals(List.of(), r.edits());
        assertEquals(Set.of(Map.of("cell", margin.text(), "block", "minecraft:chest", "reason", "protected"),
            Map.of("cell", house.text(), "block", "minecraft:barrel", "reason", "protected")),
            new HashSet<>((List<?>) r.job().snapshot().get("site_blocked")));
        assertEquals(1, r.build().sim.hub().events(0).stream().filter(e -> e.type().equals("job_site_blocked")).count());
    }

    /** A cell somebody named as protected, in the margin. */
    @Test
    void aProtectedCellInTheMarginStopsTheJobBeforeAnyWork() {
        SimWorld w = ground();
        tree(w, -1, -1);
        Cell kept = new Cell(3, 65, 1);
        w.set(kept, "minecraft:gold_block");
        SimBuild b = new SimBuild(w, BuildRig.template(Map.of(new Cell(2, 65, 1), "minecraft:oak_planks")),
            new BuildOptions(1, null, Set.of(kept), Set.of()), List.of());
        List<Edit> edits = new ArrayList<>();
        w.listen((c, was, now) -> edits.add(new Edit(c, was, now)));
        b.add("b", new Cell(-3, 65, -3), KIT);
        b.start();
        b.run(5);
        assertEquals("site_blocked", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals(List.of(Map.of("cell", kept.text(), "block", "minecraft:gold_block", "reason", "protected")), b.job.snapshot().get("site_blocked"));
        assertEquals(List.of(), edits);
    }

    /** A site cell that never loads ends the job site_unknown, not blocked, and not ready. */
    @Test
    void aSiteCellThatNeverLoadsEndsTheSiteUnknown() {
        SimWorld w = SimWorld.sparse();
        w.fill(Box.of(new Cell(-12, 50, -12), new Cell(16, 64, 16)), "minecraft:stone");
        w.fill(Box.of(new Cell(-12, 65, -12), new Cell(16, 72, 16)), "minecraft:air");
        w.unload(new Cell(3, 65, 3));
        Run r = run(w, List.of(new Cell(-3, 65, 1)), 1500);
        assertEquals(JobStatus.FAILED, r.job().status(), String.valueOf(r.job().snapshot()));
        assertEquals("site_unknown", r.job().snapshot().get("stop"));
        assertTrue(r.job().milestones().isEmpty());
    }

    /** No filler anywhere: the hole stays, the job ends site_blocked (the shortfall, Python's need_materials). */
    @Test
    void aHoleWithNoFillerToBeHadEndsTheSiteBlockedWithTheHoleOpen() {
        SimWorld w = ground();
        Cell hole = new Cell(1, 64, 3);
        w.set(hole, "minecraft:air");
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of());
        b.start();
        b.run(1500);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("site_blocked", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(hole));
        assertTrue(b.job.milestones().isEmpty());
        // and it says why: the hole is listed with no filler as the reason (#98)
        List<?> blocked = (List<?>) b.job.snapshot().get("site_blocked");
        assertEquals(1, blocked.size(), String.valueOf(b.job.snapshot()));
        Map<?, ?> entry = (Map<?, ?>) blocked.getFirst();
        assertEquals(hole.text(), entry.get("cell"));
        assertTrue(String.valueOf(entry.get("reason")).startsWith("no_filler"), String.valueOf(entry));
        assertEquals(1, b.job.snapshot().get("site_blocked_count"));
    }

    /** One body, two holes: the one next to it is filled before the far one. */
    @Test
    void fillsGoToTheCellNearestTheBodyFirst() {
        SimWorld w = ground();
        Cell near = new Cell(-1, 64, 1), far = new Cell(3, 64, 1);
        w.set(near, "minecraft:air");
        w.set(far, "minecraft:air");
        Run r = run(w, List.of(new Cell(-3, 65, 1)), 2000);
        assertEquals(JobStatus.DONE, r.job().status(), String.valueOf(r.job().snapshot()));
        assertTrue(r.indexOf(near) >= 0 && r.indexOf(near) < r.indexOf(far), r.edits().toString());
    }

    @Test
    void aLevelSiteIsReadyAtOnceAndTheStructureStarts() {
        SimWorld w = ground();
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of());
        b.start();
        b.run(1);
        assertEquals(1L, b.job.milestones().get("site_ready"));
        assertEquals("structure", b.job.snapshot().get("phase"));
    }

    private static int lyingCount(SimWorld w, String item) {
        return w.itemEntities().stream().filter(d -> d.item().equals(item)).mapToInt(Drop::count).sum();
    }

    @Test
    void hillDirtInEntityDropModeIsPickedUpAndNotOverDug() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        List<Cell> holes = new ArrayList<>();
        for (int x = -1; x <= 2; x++) {
            for (int z = -1; z <= 2; z++) {
                Cell hole = new Cell(x, 64, z);
                w.set(hole, "minecraft:air");
                holes.add(hole);
            }
        }
        for (int x = 6; x <= 10; x++) {
            for (int z = -1; z <= 3; z++) {
                w.set(new Cell(x, 65, z), "minecraft:dirt");
                w.set(new Cell(x, 66, z), "minecraft:dirt");
                w.set(new Cell(x, 67, z), "minecraft:grass_block");
            }
        }
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 66, 0), "minecraft:oak_planks");
        int[] hillBreaks = {0};
        w.listen((c, was, now) -> {
            if (c.x() >= 6 && c.y() >= 65 && "minecraft:air".equals(now)) hillBreaks[0]++;
        });
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of("minecraft:iron_shovel", 1));
        b.start();
        b.run(15_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (Cell hole : holes) assertEquals("minecraft:dirt", w.state(hole), hole.text());
        assertEquals(16, hillBreaks[0], "exact 1:1 hill dirt digging with zero over-digging");
        assertEquals(0, lyingCount(w, "minecraft:dirt"), "no uncollected dirt drops left");
    }

    @Test
    void siteCutDirtDropsInEntityDropModeAreCollectedInsteadOfDiggingHill() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        List<Cell> holes = new ArrayList<>();
        for (int x = -1; x <= 0; x++) {
            for (int z = -1; z <= 3; z++) {
                Cell hole = new Cell(x, 64, z);
                w.set(hole, "minecraft:air");
                holes.add(hole);
            }
        }
        for (int x = 2; x <= 3; x++) {
            for (int z = 0; z <= 2; z++) {
                w.set(new Cell(x, 65, z), "minecraft:dirt");
                w.set(new Cell(x, 66, z), "minecraft:grass_block");
            }
        }
        for (int x = 6; x <= 9; x++) {
            for (int z = -1; z <= 3; z++) {
                w.set(new Cell(x, 65, z), "minecraft:dirt");
                w.set(new Cell(x, 66, z), "minecraft:grass_block");
            }
        }
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 66, 0), "minecraft:oak_planks");
        int[] hillBreaks = {0};
        w.listen((c, was, now) -> {
            if (c.x() >= 6 && c.y() >= 65 && "minecraft:air".equals(now)) hillBreaks[0]++;
        });
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of("minecraft:iron_shovel", 1));
        b.start();
        b.run(15_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (Cell hole : holes) assertEquals("minecraft:dirt", w.state(hole), hole.text());
        assertEquals(0, hillBreaks[0], "site cut drops alone cover the 10 fills without touching the hill");
    }

    @Test
    void largeFillCountInEntityDropModeBorrowsInStackSizedBatches() {
        SimWorld w = new SimWorld().drops(SimWorld.DropMode.ENTITIES);
        w.fill(Box.of(new Cell(-22, 50, -22), new Cell(30, 64, 30)), "minecraft:stone");
        List<Cell> holes = new ArrayList<>();
        for (int x = 0; x <= 7 && holes.size() < 75; x++) {
            for (int z = -1; z <= 8 && holes.size() < 75; z++) {
                Cell hole = new Cell(x, 64, z);
                w.set(hole, "minecraft:air");
                holes.add(hole);
            }
        }
        for (int x = 12; x <= 18; x++) {
            for (int z = -1; z <= 8; z++) {
                w.set(new Cell(x, 65, z), "minecraft:dirt");
                w.set(new Cell(x, 66, z), "minecraft:grass_block");
            }
        }
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        int[] hillBreaks = {0};
        w.listen((c, was, now) -> {
            if (c.x() >= 12 && c.y() >= 65 && "minecraft:air".equals(now)) hillBreaks[0]++;
        });
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 4), Map.of("minecraft:iron_shovel", 1));
        b.start();
        int[] maxLying = {0};
        b.run(job -> {
            maxLying[0] = Math.max(maxLying[0], lyingCount(w, "minecraft:dirt"));
            return false;
        }, 40_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (Cell hole : holes) assertEquals("minecraft:dirt", w.state(hole), hole.text());
        assertEquals(75, hillBreaks[0], "exact 1:1 hill dirt digging across batches");
        assertTrue(maxLying[0] <= SiteRules.BORROW_MAX, "max lying dirt " + maxLying[0] + " <= " + SiteRules.BORROW_MAX);
        assertEquals(0, lyingCount(w, "minecraft:dirt"), "no uncollected dirt drops left");
    }

    @Test
    void multiBotHillDirtInEntityDropModeParallelizesWithoutOverDigging() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        List<Cell> holes = new ArrayList<>();
        for (int x = -1; x <= 2; x++) {
            for (int z = -1; z <= 3; z++) {
                Cell hole = new Cell(x, 64, z);
                w.set(hole, "minecraft:air");
                holes.add(hole);
            }
        }
        for (int x = 6; x <= 9; x++) {
            for (int z = -1; z <= 3; z++) {
                w.set(new Cell(x, 65, z), "minecraft:dirt");
                w.set(new Cell(x, 66, z), "minecraft:dirt");
                w.set(new Cell(x, 67, z), "minecraft:grass_block");
            }
        }
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 66, 0), "minecraft:oak_planks");
        int[] hillBreaks = {0};
        w.listen((c, was, now) -> {
            if (c.x() >= 6 && c.y() >= 65 && "minecraft:air".equals(now)) hillBreaks[0]++;
        });
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(5, 65, -1), Map.of("minecraft:iron_shovel", 1));
        b.add("b1", new Cell(5, 65, 3), Map.of("minecraft:iron_shovel", 1));
        b.start();
        b.run(20_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        for (Cell hole : holes) assertEquals("minecraft:dirt", w.state(hole), hole.text());
        assertEquals(20, hillBreaks[0], "two bots still dig exact 1:1 hill dirt");
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> bodies = (Map<String, Map<String, Object>>) b.job.snapshot().get("bodies");
        bodies.forEach((id, s) -> {
            assertTrue((int) s.get("broken") > 0, id + " broke: " + s);
            assertTrue((int) s.get("placed") > 0, id + " placed: " + s);
        });
        assertEquals(0, lyingCount(w, "minecraft:dirt"), "no uncollected dirt drops left");
    }

    @Test
    void lostDirtDropInLavaTriggersExactReplacementDig() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        Cell holeA = new Cell(0, 64, 1), holeB = new Cell(1, 64, 1);
        w.set(holeA, "minecraft:air");
        w.set(holeB, "minecraft:air");
        w.set(new Cell(5, 64, 1), "minecraft:lava");
        w.set(new Cell(5, 65, 1), "minecraft:dirt");
        w.set(new Cell(6, 65, 1), "minecraft:dirt");
        w.set(new Cell(7, 65, 1), "minecraft:dirt");
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 66, 0), "minecraft:oak_planks");
        int[] hillBreaks = {0};
        w.listen((c, was, now) -> {
            if (c.x() >= 5 && c.y() >= 65 && "minecraft:air".equals(now)) hillBreaks[0]++;
        });
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of("minecraft:iron_shovel", 1));
        b.start();
        b.run(10_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:dirt", w.state(holeA));
        assertEquals("minecraft:dirt", w.state(holeB));
        assertEquals(3, hillBreaks[0], "1 burned drop replaced by 1 extra dig");
    }

    @Test
    void templateUsingDirtDoesNotChaseSurplusHillDirtInCleanup() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        Cell holeA = new Cell(-1, 64, 1), holeB = new Cell(-1, 64, 2);
        w.set(holeA, "minecraft:air");
        w.set(holeB, "minecraft:air");
        for (int z = 0; z <= 3; z++) {
            w.set(new Cell(5, 65, z), "minecraft:dirt");
            w.set(new Cell(5, 66, z), "minecraft:dirt");
            w.set(new Cell(5, 67, z), "minecraft:grass_block");
        }
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 4; x++) for (int z = 0; z <= 4; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        Cell dirtCell = new Cell(0, 65, 0);
        house.put(dirtCell, "minecraft:dirt");
        house.put(new Cell(1, 66, 0), "minecraft:oak_planks");
        house.put(new Cell(1, 67, 0), "minecraft:oak_planks");
        Set<Cell> seen = new HashSet<>();
        w.listen((c, was, now) -> seen.add(c));
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults(), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of("minecraft:oak_planks", 26, "minecraft:iron_shovel", 1));
        b.start();
        b.run(15_000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("done", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:dirt", w.state(holeA));
        assertEquals("minecraft:dirt", w.state(holeB));
        assertEquals("minecraft:dirt", w.state(dirtCell));
        assertTrue(seen.contains(new Cell(5, 67, 0)), "mound was cleared");
        assertTrue(lyingCount(w, "minecraft:dirt") > 0, "surplus site dirt drops left untouched by cleanup");
    }

    @Test
    void aHighFloatingLeafInSiteIsClearedWithScaffoldingAndCleanedUp() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        Cell leaf = new Cell(1, 72, 1);
        w.set(leaf, LEAVES);
        Cell chest = new Cell(-4, 65, -3);
        w.putContainer(chest, "minecraft:barrel", Map.of("minecraft:scaffolding", 16));
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 73, 0), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of(chest));
        b.add("b0", new Cell(-3, 65, 1), KIT);
        b.add("b1", new Cell(5, 65, 1), KIT);
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertTrue(b.job.milestones().containsKey("site_ready"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(leaf));
        assertTrue(b.job.board().scaffolds().isEmpty(), "site scaffolds cleaned up: " + b.job.board().scaffolds());
        assertEquals(0, lyingCount(w, "minecraft:scaffolding"), "no scaffolding drops left lying");
    }

    @Test
    void aHighFloatingLeafWithNothingToClimbOnEndsSiteBlocked() {
        SimWorld w = ground();
        Cell leaf = new Cell(1, 72, 1);
        w.set(leaf, LEAVES);
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 73, 0), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), Map.of("minecraft:wooden_axe", 1, "minecraft:wooden_shovel", 1));
        b.start();
        b.run(1500);
        assertEquals(JobStatus.FAILED, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("site_blocked", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertTrue(b.job.now() < 1500, "ended promptly: " + b.job.now());
        assertEquals(LEAVES, w.state(leaf));
        assertTrue(b.job.shortfall().containsKey("minecraft:scaffolding"), String.valueOf(b.job.snapshot()));
    }

    @Test
    void aHighFloatingLeafIsClearedFromADirtPillarWhereThereIsNoScaffolding() {
        SimWorld w = ground();
        Cell leaf = new Cell(1, 72, 1);
        w.set(leaf, LEAVES);
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 73, 0), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of());
        b.add("b0", new Cell(-3, 65, 1), KIT);
        b.start();
        b.run(1500);
        assertEquals("until_site", b.job.snapshot().get("stop"), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(leaf));
        assertTrue(b.job.board().scaffolds().isEmpty(), "the pillar is gone: " + b.job.board().scaffolds());
        for (int y = 65; y <= 73; y++) for (int x = -5; x <= 7; x++) for (int z = -5; z <= 7; z++) {
            assertEquals("minecraft:air", w.state(new Cell(x, y, z)), x + "," + y + "," + z);
        }
    }

    @Test
    void teammateWaitingOnPeerScaffoldPlanReportsShareDone() {
        SimWorld w = ground().drops(SimWorld.DropMode.ENTITIES);
        Cell leaf = new Cell(1, 72, 1);
        w.set(leaf, LEAVES);
        Cell chest = new Cell(-10, 65, -3);
        w.putContainer(chest, "minecraft:barrel", Map.of("minecraft:scaffolding", 16));
        Map<Cell, String> house = new LinkedHashMap<>();
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 2; z++) house.put(new Cell(x, 65, z), "minecraft:oak_planks");
        house.put(new Cell(0, 73, 0), "minecraft:oak_planks");
        SimBuild b = new SimBuild(w, BuildRig.template(house), BuildOptions.defaults().withUntil(BuildOptions.UNTIL_SITE), List.of(chest));
        b.add("b0", new Cell(-3, 65, 1), KIT);
        b.add("b1", new Cell(5, 65, 1), KIT);
        b.start();
        b.run(6000);
        assertEquals(JobStatus.DONE, b.job.status(), String.valueOf(b.job.snapshot()));
        assertEquals("minecraft:air", w.state(leaf));
        assertTrue(b.job.board().scaffolds().isEmpty(), "site scaffolds cleaned up: " + b.job.board().scaffolds());
        boolean anyShareDone = b.sim.hub().events(0).stream().anyMatch(e ->
            "job_wait".equals(e.type()) && BuildJob.SHARE_DONE.equals(e.data().get("reason")));
        assertTrue(anyShareDone, "expected idle teammate share_done event: " + b.sim.hub().events(0));
    }
}
