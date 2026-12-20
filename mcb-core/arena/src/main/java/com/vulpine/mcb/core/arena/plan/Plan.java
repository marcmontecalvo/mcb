package com.vulpine.mcb.core.arena.plan;

import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An arena plan: a size, ordered block fills in local coordinates from the min corner, markers (team pads and entries,
 * mob spawns, the spectator) and capacity. It is the contract between the generators ({@code core.arena.design}) and the
 * mod that places, protects and fills an arena. Marker cells are feet cells (the air a player or mob stands in). Parsing
 * keeps whatever it was given; {@link PlanValidator} says whether it is usable.
 *
 * @param size      x, y and z extent as a cell
 * @param spectator null when the plan has none (the validator says so)
 * @param description one line for help texts; null when absent
 */
public record Plan(int schema, String name, Cell size, List<Fill> fills, Map<String, Team> teams, List<Cell> mobSpawns,
                   Cell spectator, Capacity capacity, String description) {

    /** A box of cells set to one block. {@code from} and {@code to} are kept as written. */
    public record Fill(Cell from, Cell to, String block) {
        public Cell min() {
            return new Cell(Math.min(from.x(), to.x()), Math.min(from.y(), to.y()), Math.min(from.z(), to.z()));
        }

        public Cell max() {
            return new Cell(Math.max(from.x(), to.x()), Math.max(from.y(), to.y()), Math.max(from.z(), to.z()));
        }

        /** True when any axis runs backwards (from above to). */
        public boolean reversed() {
            return from.x() > to.x() || from.y() > to.y() || from.z() > to.z();
        }

        public long volume() {
            Cell lo = min(), hi = max();
            return (long) (hi.x() - lo.x() + 1) * (hi.y() - lo.y() + 1) * (hi.z() - lo.z() + 1);
        }

        /** Pieces of at most {@code limit} blocks, halving the longest axis (the first of equals). */
        public List<Fill> split(long limit) {
            if (volume() <= limit) return List.of(this);
            int[] lo = {from.x(), from.y(), from.z()}, hi = {to.x(), to.y(), to.z()};
            int axis = 0;
            for (int a = 1; a < 3; a++) if (hi[a] - lo[a] > hi[axis] - lo[axis]) axis = a;
            int mid = Math.floorDiv(lo[axis] + hi[axis], 2);
            int[] firstHi = hi.clone(), secondLo = lo.clone();
            firstHi[axis] = mid;
            secondLo[axis] = mid + 1;
            List<Fill> out = new ArrayList<>(new Fill(from, cell(firstHi), block).split(limit));
            out.addAll(new Fill(cell(secondLo), to, block).split(limit));
            return out;
        }

        private static Cell cell(int[] c) {
            return new Cell(c[0], c[1], c[2]);
        }
    }

    /** One team's start pads and its entry cell (null when the plan gave none). */
    public record Team(List<Cell> pads, Cell entry) {}

    public record Capacity(int teams, int perTeam, int mobs) {}

    public Plan withSchema(int value) {
        return new Plan(value, name, size, fills, teams, mobSpawns, spectator, capacity, description);
    }

    public Plan withName(String value) {
        return new Plan(schema, value, size, fills, teams, mobSpawns, spectator, capacity, description);
    }

    public Plan withSize(Cell value) {
        return new Plan(schema, name, value, fills, teams, mobSpawns, spectator, capacity, description);
    }

    public Plan withFills(List<Fill> value) {
        return new Plan(schema, name, size, value, teams, mobSpawns, spectator, capacity, description);
    }

    public Plan withTeams(Map<String, Team> value) {
        return new Plan(schema, name, size, fills, value, mobSpawns, spectator, capacity, description);
    }

    public Plan withMobSpawns(List<Cell> value) {
        return new Plan(schema, name, size, fills, teams, value, spectator, capacity, description);
    }

    public Plan withSpectator(Cell value) {
        return new Plan(schema, name, size, fills, teams, mobSpawns, value, capacity, description);
    }

    public Plan withCapacity(Capacity value) {
        return new Plan(schema, name, size, fills, teams, mobSpawns, spectator, value, description);
    }

    public Plan withDescription(String value) {
        return new Plan(schema, name, size, fills, teams, mobSpawns, spectator, capacity, value);
    }

    /** Blocks the plan places in all, counting overlaps (the build is sliced over ticks by this). */
    public long totalCells() {
        long n = 0;
        for (Fill fill : fills) n += fill.volume();
        return n;
    }
}
