package com.vulpine.mcb.core.build;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.build.rules.Gate;
import com.vulpine.mcb.core.build.rules.Materials;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Verdict;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.TerrainBlocks;
import com.vulpine.mcb.core.job.ClaimKey;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Which of the job's own blocks a body with no other way out takes out: the last resort, after a walk or a door, a
 * fall it survives and a scaffold column. A block qualifies only when a worker of this job placed it or it is loose ground the drawing holds, nothing says
 * to leave it (a person's protected cell, a container, another job's cell, a door, a station, a bed), nothing rests
 * on it or would flow in, and it can be put back: its own item drops, or there is one more of it than the build
 * needs. The fewest blocks win; among equals the ones that need no spare, then the shorter way out.
 */
final class BreakOut {
    /**
     * The most blocks one way out takes: a wall two thick, or one too high to step over with a single block out. On a wide site three, for a wall
     * with a floor behind it: three bots sat in a hole between two floors of the tower for an hour (live, December 31).
     */
    static final int MOST = 2, MOST_OF_WIDE = 3;
    /** Blocks a body falls without harm. */
    private static final int FALL = 3;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** As {@link #FACES}, and a block up beside it: the lid over the head, and the floor one steps out over. */
    private static final int[][] AND_A_STEP = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}, {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}};
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    /** The blocks to take out, in the order they come out, and the cell outside that the way out comes to. */
    record Found(List<Cell> blocks, Cell exit) {
        Found {
            blocks = List.copyOf(blocks);
        }
    }

    /** A set of blocks that opens a way: how many of them take a spare to put back, and the way. */
    private record Way(List<Cell> blocks, int spares, List<Cell> route) {}

    /** A hole of no more cells than this is worth looking deeper for, and so many of the sets that open it are followed: each may take a search of the whole site. */
    private static final int HOLE = 24, WAYS = 40;

    /** Blocks looked at, the nearest to the body: a pocket can be all the space under a mansion. */
    private static final int LOOKED_AT = 400;

    /** Loose ground a body digs through with anything. Turf comes out as dirt, so it takes a spare as any block that does not drop itself. */
    private static final Set<String> GROUND = Set.of("minecraft:dirt", "minecraft:grass_block");

    /** Pieces of scaffolding that reach the floor of the next storey. */
    private static final int A_TOWER = 16;

    private final Crew crew;
    private final Body body;
    private final Cell feet;
    private final Set<Cell> pocket;
    private final Predicate<Cell> past;
    private final boolean fellShort;
    private final boolean deep;
    private final boolean knownWays;
    private final long tick;

    private BreakOut(Crew crew, Egress egress, Body body, Set<Cell> pocket, boolean fellShort, boolean deep, long tick) {
        this.crew = crew;
        this.body = body;
        this.feet = body.pose().cell();
        this.pocket = pocket;
        this.past = egress.past(feet);
        this.fellShort = fellShort;
        this.deep = deep;
        this.knownWays = crew.wide() && Egress.room(crew).contains(feet);
        this.tick = tick;
    }

    /**
     * The blocks to break for the body, shut into {@code pocket}; null when none that may be broken lets it out, or
     * when a fall leads out as things are (nothing is broken for that). {@code fellShort}: the walk down the fall out
     * of the pocket as it stands failed, so that fall is no way out; a walk, or a fall by the opened cells, is.
     */
    static Found find(Crew crew, Egress egress, Body body, Set<Cell> pocket, boolean fellShort, long tick) {
        return find(crew, egress, body, pocket, fellShort, false, tick);
    }

    /** With {@code deep} ways of {@link #MOST_OF_WIDE} blocks too, which takes long: once for a place as it is. */
    static Found find(Crew crew, Egress egress, Body body, Set<Cell> pocket, boolean fellShort, boolean deep, long tick) {
        return new BreakOut(crew, egress, body, pocket, fellShort, deep, tick).search();
    }

    private Found search() {
        if (way(Map.of(), feet) != null) return null;
        List<Cell> near = beside().stream().sorted(Comparator.comparingLong(feet::distanceSquared).thenComparing(Comparator.naturalOrder()))
            .filter(c -> breakable(crew, body, c, tick)).limit(LOOKED_AT).sorted().toList();
        Found one = best(near.stream().map(List::of).toList());
        if (one != null) return one;
        Found two = best(pairs(near, FACES));
        if (two != null || !deep || pocket.size() > HOLE) return two;
        // which of them open a place at all is known for little, where it leads is not
        List<List<Cell>> steps = pairs(near, AND_A_STEP);
        two = best(steps.stream().filter(this::opens).limit(WAYS).toList());
        if (two != null) return two;
        Set<List<Cell>> more = new LinkedHashSet<>();
        for (List<Cell> pair : steps) {
            for (Cell c : pair) {
                for (int[] d : FACES) {
                    Cell third = c.offset(d[0], d[1], d[2]);
                    if (pair.contains(third) || !breakable(crew, body, third, tick)) continue;
                    Set<Cell> three = new TreeSet<>(pair);
                    three.add(third);
                    more.add(List.copyOf(three));
                }
            }
        }
        return best(more.stream().filter(this::opens).limit(WAYS).toList());
    }

    private List<List<Cell>> pairs(List<Cell> near, int[][] beside) {
        Set<List<Cell>> pairs = new LinkedHashSet<>();
        for (Cell first : near) {
            for (int[] d : beside) {
                Cell second = first.offset(d[0], d[1], d[2]);
                if (!second.equals(first) && breakable(crew, body, second, tick)) {
                    pairs.add(List.copyOf(new TreeSet<>(List.of(first, second))));
                }
            }
        }
        return List.copyOf(pairs);
    }

    /** With these out a walk leads from the hole to a cell that is neither of it nor theirs. */
    private boolean opens(List<Cell> blocks) {
        Set<Cell> behind = BreakOuts.behind(pocket, blocks);
        return crew.reach().beyond(pocket, air(blocks), Set.of(), HOLE * 4, c -> !behind.contains(c)) != null;
    }

    /** The template cells a body in the pocket walks against: round its feet and head, over a step, and under it. */
    private Set<Cell> beside() {
        Set<Cell> out = new TreeSet<>();
        for (Cell p : pocket) {
            for (int[] d : SIDES) for (int dy = -1; dy <= 2; dy++) out.add(p.offset(d[0], dy, d[1]));
            out.add(p.offset(0, -1, 0));
            out.add(p.offset(0, 2, 0));
        }
        out.removeAll(pocket);
        if (bowl(crew, body, feet)) out.add(feet);
        out.removeIf(c -> crew.board.index(c) < 0);
        return out;
    }

    /**
     * A block the job may take out of its own wall and put back. Asked again before the break: what was so when the
     * way was chosen need not be so when the body gets to it.
     */
    static boolean breakable(Crew crew, Body body, Cell c, long tick) {
        BuildBoard board = crew.board;
        String target = board.template().cells().get(c);
        if (target == null || board.template().data().containsKey(c) || board.verdict(c) != Verdict.OK || !ours(board, c)) return false;
        if (crew.guarded().contains(c) || crew.ownedByOther(c) || crew.openings.held().contains(c)) return false;
        if (crew.deferrals.deferred(c, tick) || crew.claims().heldByOther(ClaimKey.cell(c), body.id(), tick)) return false;
        WorldView world = board.world();
        BlockFacts facts = board.facts();
        String state = world.state(c);
        BlockState s = States.parse(state);
        String name = s.name();
        // a positive list: containers, stations, spawners, beds and doors are not on it
        // a carpet makes the block under it a hair too high to step up on, and lies there again as soon as it is put back
        boolean carpet = name.endsWith("_carpet") && !name.equals("minecraft:moss_carpet");
        if (!(carpet || bowl(crew, body, c) || TerrainBlocks.BREAKABLE.contains(name) || name.endsWith("_concrete_powder") || name.endsWith("_stairs") || name.endsWith("_slab"))) return false;
        if (!carpet && States.supportKind(s, facts) != null) return false;
        if (wouldFall(crew, name, c)) return false;
        String above = world.state(c.offset(0, 1, 0));
        if (above == null || States.isScaffolding(above) || facts.of(States.parse(above).name()).gravity()) return false;
        for (int[] d : FACES) {
            String beside = world.state(c.offset(d[0], d[1], d[2]));
            if (beside == null || States.isWet(beside)) return false;
        }
        if (stoodOn(crew, c)) return false;
        Map<String, Integer> cost = Materials.cost(target, facts);
        return cost.size() == 1 && cost.values().iterator().next() == 1
            && crew.reach().harvests(state, body.inventory().counts().keySet());
    }

    /**
     * The hopper the body itself stands in: under a low ceiling nobody jumps out of its bowl, and a player takes it out, leaves below and puts it back from
     * there. So the last piston over a closed room is set, from the hole in its floor (live base, January 1).
     */
    private static boolean bowl(Crew crew, Body body, Cell c) {
        return crew.wide() && c.equals(body.pose().cell()) && "minecraft:hopper".equals(States.parse(String.valueOf(crew.board.world().state(c))).name());
    }

    /** It does not stay there when it is put back: what falls lies there again only when there is something under it. */
    static boolean wouldFall(Crew crew, String name, Cell c) {
        BlockFacts facts = crew.board.facts();
        return facts.of(name).gravity() && !States.isSolid(crew.board.world().state(c.offset(0, -1, 0)), facts);
    }

    /** Somebody stands on the block who would come to harm without it, or who is not shut in and works there. A few steps down hurt nobody. */
    static boolean stoodOn(Crew crew, Cell c) {
        Cell feet = c.offset(0, 1, 0);
        if (crew.members().values().stream().noneMatch(m -> m.pose().cell().equals(feet))) return false;
        return !soft(crew.board, c) || new Egress(crew).trap(feet) == null;
    }

    /** Under the block is a floor, no further down than a body falls unhurt. */
    private static boolean soft(BuildBoard board, Cell c) {
        for (int down = 1; down <= FALL; down++) {
            String state = board.world().state(c.offset(0, -down, 0));
            if (state != null && States.isSolid(state, board.facts())) return true;
            if (!BlockState.isAir(String.valueOf(state))) return false;
        }
        return false;
    }

    /**
     * The job answers for the block: a worker placed it, or it is loose ground the drawing takes in and found there. A walk
     * leaves that alone as it does any block of the drawing, so nothing else gets a body through it. Two bots stood shut in between
     * the chests of a machine, on grass over a room with a way out (giant base, December 31).
     */
    static boolean ours(BuildBoard board, Cell c) {
        return board.placedByJob(c) || GROUND.contains(States.parse(board.world().state(c)).name());
    }

    private Found best(List<List<Cell>> sets) {
        List<Way> ways = new ArrayList<>();
        for (List<Cell> blocks : sets) {
            if (crew.breakOuts.givenUp(blocks, tick)) continue;
            int spares = spares(blocks);
            if (spares < 0 || !holdsNothing(blocks)) continue;
            List<Cell> route = way(air(blocks), feet);
            if (route != null) ways.add(new Way(blocks, spares, route));
        }
        ways.sort(Comparator.comparingInt(Way::spares).thenComparingInt(w -> w.route().size())
            .thenComparing(w -> w.blocks().getFirst()).thenComparing(w -> w.blocks().getLast()));
        for (Way w : ways) {
            List<Cell> order = order(w.blocks());
            if (order == null) continue;
            Cell exit = exit(w);
            if (exit != null && comesBack(w.blocks(), exit)) return new Found(order, exit);
        }
        return null;
    }

    /** A way out from {@code from} with {@code placed} in the world: a walk, or a fall the body survives. */
    private List<Cell> way(Map<Cell, String> placed, Cell from) {
        if (placed.containsKey(from)) { // the hopper it stood in: the way goes on from where it lands
            WorkReach then = crew.reach().with(placed);
            Cell land = null;
            for (int down = 1; down <= FALL && land == null; down++) if (then.world().standable(from.offset(0, -down, 0))) land = from.offset(0, -down, 0);
            if (land == null) return null;
            List<Cell> on = wayFrom(placed, land);
            if (on == null) return null;
            List<Cell> all = new ArrayList<>(List.of(from));
            all.addAll(on);
            return all;
        }
        return wayFrom(placed, from);
    }

    private List<Cell> wayFrom(Map<Cell, String> placed, Cell from) {
        // no search from the middle of a wide site gets to its edge: what the crew knows of the ways out does
        if (knownWays) {
            List<Cell> walk = crew.waysOut.from(from, placed);
            if (walk != null || fellShort) return walk;
            // or through the floor, into a room that has one
            return crew.reach().dropOut(from, placed, past, body.vitals().health());
        }
        List<Cell> down = crew.reach().dropOut(from, placed, past, body.vitals().health());
        if (!fellShort || down == null) return down;
        List<Cell> walk = crew.reach().wayOut(from, placed, past);
        if (walk != null) return walk;
        // not the fall that failed: one that goes by an opened cell, or that is nowhere in the pocket
        return down.stream().noneMatch(pocket::contains) || placed.keySet().stream().anyMatch(c -> passes(down, c))
            ? down : null;
    }

    /** The body's feet or head are in the cell somewhere along the way, a fall from step to step included. */
    static boolean passes(List<Cell> way, Cell c) {
        Cell at = way.getFirst();
        for (Cell to : way) {
            if (to.x() == c.x() && to.z() == c.z() && c.y() >= Math.min(at.y(), to.y()) && c.y() <= Math.max(at.y(), to.y()) + 1) {
                return true;
            }
            at = to;
        }
        return false;
    }

    private static Map<Cell, String> air(List<Cell> blocks) {
        Map<Cell, String> out = new HashMap<>();
        for (Cell c : blocks) out.put(c, BlockState.AIR);
        return out;
    }

    /** How many of the blocks do not drop what puts them back, for a body whose tool gets them ({@link #breakable}); -1 when there is no spare for one of those. */
    private int spares(List<Cell> blocks) {
        Map<String, Integer> need = new HashMap<>();
        for (Cell c : blocks) {
            String item = Materials.cost(crew.board.template().cells().get(c), crew.board.facts()).keySet().iterator().next();
            if (!Openings.dropsForATool(States.parse(crew.board.world().state(c)).name(), item)) need.merge(item, 1, Integer::sum);
        }
        int all = 0;
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            if (crew.spare(e.getKey()) < e.getValue()) return -1;
            all += e.getValue();
        }
        return all;
    }

    /** Nothing beside the blocks hangs on them. */
    private boolean holdsNothing(List<Cell> blocks) {
        return holdsNothing(crew, blocks, c -> false);
    }

    /** But for what of it may come down with them. */
    static boolean holdsNothing(Crew crew, List<Cell> blocks, Predicate<Cell> spared) {
        WorldView world = crew.board.world();
        BlockFacts facts = crew.board.facts();
        WorldView out = Openings.over(world, air(blocks));
        for (Cell c : blocks) {
            for (int[] d : FACES) {
                Cell n = c.offset(d[0], d[1], d[2]);
                String state = world.state(n);
                if (blocks.contains(n) || spared.test(n) || state == null || States.REPLACEABLE.contains(States.parse(state).name())) continue;
                if (Gate.check(n, state, world, facts) == null && Gate.check(n, state, out, facts) != null) return false;
            }
        }
        return true;
    }

    /** The order the blocks can be broken in from inside, the upper first where either can; null when in none. */
    private List<Cell> order(List<Cell> blocks) {
        List<Cell> high = new ArrayList<>(blocks);
        high.sort(Comparator.comparingInt((Cell c) -> -c.y()).thenComparing(Comparator.naturalOrder()));
        if (breakableInTurn(high)) return high;
        List<Cell> low = high.reversed();
        return high.size() > 1 && breakableInTurn(low) ? low : null;
    }

    private boolean breakableInTurn(List<Cell> blocks) {
        for (int i = 0; i < blocks.size(); i++) {
            WorkReach then = crew.reach().with(air(blocks.subList(0, i)));
            BuildTask breaking = Openings.breaking(blocks.get(i));
            // from right where it is, as ShutIn does it: on a slab in a gap a body stands in no spot anybody would choose
            if (then.check(body.pose(), breaking) != null && then.spots(feet, List.of(breaking), Set.of()).spots().isEmpty()) return false;
        }
        return true;
    }

    /** The first cell of the way, out from behind the blocks, that still leads out with the blocks back. */
    private Cell exit(Way w) {
        Set<Cell> behind = BreakOuts.behind(pocket, w.blocks());
        if (knownWays) {
            // the way the crew knows of ends at the edge of the site, too far off to put the blocks back from: the first cell that is out will do
            Set<Cell> shut = Set.copyOf(crew.waysOut.pockets());
            Cell near = crew.reach().beyond(pocket, air(w.blocks()), Set.of(), LOOKED_AT * 10,
                c -> !behind.contains(c) && !shut.contains(c) && way(Map.of(), c) != null);
            if (near != null) return near; // else it falls further than a walk does: where the way has it land
        }
        for (Cell c : w.route()) {
            if (!behind.contains(c) && way(Map.of(), c) != null) return c;
        }
        return null;
    }

    /** The crew of a wide site puts a block that is out of reach from below back by a tower, as any other of the build. */
    private boolean byScaffold() {
        return knownWays && crew.stock().getOrDefault(ScaffoldPlans.ITEM, 0) >= A_TOWER;
    }

    /** From outside, the blocks can go back in, the lower first. */
    private boolean comesBack(List<Cell> blocks, Cell exit) {
        List<Cell> low = new ArrayList<>(blocks);
        low.sort(Comparator.comparingInt(Cell::y).thenComparing(Comparator.naturalOrder()));
        for (int i = 0; i < low.size(); i++) {
            Cell c = low.get(i);
            String target = crew.board.template().cells().get(c);
            BuildTask back = new BuildTask(BuildTask.Kind.PLACE, c, States.placeState(target), null,
                Materials.cost(target, crew.board.facts()), null, false, 0, true, false, false, false);
            if (crew.reach().with(air(low.subList(i, low.size()))).spots(exit, List.of(back), pocket).spots().isEmpty()) return byScaffold();
        }
        return true;
    }
}
