package com.vulpine.mcb.core.tend;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sticky pistons, drawn out, that move one another: a door whose wall is pulled back by a first one, and then pulled aside, together with that one, by
 * two more. {@link Strokes} knows what a single piston takes along. Here the picture with all of them in is worked out from the drawing. The tower's
 * hidden door stood open like that, and the bots took out of it what they held for rubbish and put the wall back, all night (live, January 1).
 */
final class PistonChains {
    private static final String HEAD = "minecraft:piston_head", STICKY = "minecraft:sticky_piston";

    /** The cells of some pistons that work together: what stands there with all of them in, and where the block of a cell has gone. */
    private record Chain(Map<Cell, String> in, Map<Cell, Cell> gone, Set<Cell> pistons) {}

    private final Map<Cell, String> plan;
    private final Map<Cell, Chain> at = new HashMap<>();

    PistonChains(Map<Cell, String> plan) {
        this.plan = plan;
        Map<Cell, int[]> out = new HashMap<>();
        plan.forEach((cell, state) -> {
            if (!state.startsWith(STICKY + "[") || !"true".equals(BlockState.property(state, "extended"))) return;
            int[] ahead = Machines.way(BlockState.property(state, "facing"));
            if (ahead != null) out.put(cell, ahead);
        });
        Map<Cell, List<Cell>> touching = new HashMap<>();
        out.forEach((p, ahead) -> reach(p, ahead).forEach(c -> touching.computeIfAbsent(c, k -> new ArrayList<>()).add(p)));
        Set<Cell> seen = new HashSet<>();
        for (Cell p : out.keySet()) {
            if (!seen.add(p)) continue;
            List<Cell> group = new ArrayList<>();
            Deque<Cell> next = new ArrayDeque<>(List.of(p));
            while (!next.isEmpty()) {
                Cell one = next.poll();
                group.add(one);
                for (Cell c : reach(one, out.get(one))) for (Cell other : touching.get(c)) if (seen.add(other)) next.add(other);
            }
            if (group.size() > 1) pulledIn(group, out);
        }
    }

    private static List<Cell> reach(Cell piston, int[] ahead) {
        return List.of(piston, go(piston, ahead), go(go(piston, ahead), ahead));
    }

    private void pulledIn(List<Cell> group, Map<Cell, int[]> ways) {
        Map<Cell, String> now = new HashMap<>();
        for (Cell p : group) for (Cell c : reach(p, ways.get(p))) now.put(c, plan.getOrDefault(c, BlockState.AIR));
        Map<Cell, Cell> origin = new HashMap<>();
        now.keySet().forEach(c -> origin.put(c, c));
        List<Cell> left = new ArrayList<>(group.stream().sorted().toList());
        // each by itself is a stroke, unless one waits for another to be in
        if (group.stream().map(p -> now.get(go(go(p, ways.get(p)), ways.get(p)))).noneMatch(PistonChains::held)) return;
        for (boolean any = true; any; ) {
            any = false;
            for (Cell p : List.copyOf(left)) {
                int[] ahead = ways.get(p);
                Cell head = go(p, ahead), first = go(head, ahead);
                String pulled = now.get(first), name = BlockState.name(pulled);
                if (name.equals("minecraft:slime_block") || name.equals("minecraft:honey_block")) return; // takes more along than this looks at
                if (held(pulled)) continue; // until that one is in
                now.put(p, now.get(p).replace("extended=true", "extended=false"));
                now.put(head, pulled);
                now.put(first, BlockState.AIR);
                origin.put(head, origin.get(first));
                origin.remove(first);
                left.remove(p);
                any = true;
            }
        }
        if (!left.isEmpty()) return; // what never comes in has no such picture
        Map<Cell, Cell> gone = new HashMap<>();
        origin.forEach((to, from) -> {
            if (!to.equals(from)) gone.put(from, to);
        });
        Set<Cell> pistons = new HashSet<>();
        now.forEach((c, s) -> {
            if (BlockState.name(s).equals(STICKY)) pistons.add(c);
        });
        Chain chain = new Chain(Map.copyOf(now), Map.copyOf(gone), Set.copyOf(pistons));
        now.keySet().forEach(c -> at.put(c, chain));
    }

    /** A piston that is out, or its arm: nothing pulls that. */
    private static boolean held(String state) {
        return BlockState.name(state).equals(HEAD) || "true".equals(BlockState.property(state, "extended"));
    }

    Set<Cell> with(Cell cell) {
        Chain chain = at.get(cell);
        return chain == null ? Set.of() : chain.in.keySet();
    }

    /** All the pistons are in, and the cell is as it is then: what has come there, or nothing, and the block that is gone stands where they took it. */
    boolean moved(Cell cell, WorldView world) {
        Chain chain = at.get(cell);
        if (chain == null) return false;
        for (Cell c : chain.in.keySet()) if (Dials.moving(world.state(c))) return true;
        for (Cell p : chain.pistons) {
            String now = world.state(p), then = chain.in.get(p);
            if (now == null || !BlockState.name(now).equals(STICKY) || !"false".equals(BlockState.property(now, "extended"))
                || !BlockState.property(then, "facing").equals(BlockState.property(now, "facing"))) return false;
        }
        String drawn = plan.getOrDefault(cell, BlockState.AIR), then = chain.in.get(cell), now = world.state(cell);
        if (now == null || BlockState.name(then).equals(BlockState.name(drawn)) || !BlockState.name(now).equals(BlockState.name(then))) return false;
        Cell to = chain.gone.get(cell);
        if (!BlockState.isAir(then) || to == null) return true;
        return BlockState.name(String.valueOf(world.state(to))).equals(BlockState.name(drawn));
    }

    private static Cell go(Cell cell, int[] way) {
        return cell.offset(way[0], way[1], way[2]);
    }
}
