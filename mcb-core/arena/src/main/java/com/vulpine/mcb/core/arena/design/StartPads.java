package com.vulpine.mcb.core.arena.design;

import com.vulpine.mcb.core.arena.plan.Grid;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.Reach;
import com.vulpine.mcb.core.arena.plan.Walker;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Start pads for every team on any arena. A design draws the bases it has walls and rugs for (two teams of two on the
 * duel); this adds the other teams, each as far from everyone else as the floor allows, and gives every team more pads
 * around its first. Only the markers change, never a block, so an arena that stands already needs no rebuilding.
 */
final class StartPads {
    /** Pads a team gets where the floor has room; a bigger team shares them ({@link PlanLimits#PLAYERS_PER_PAD}). */
    static final int PADS = 16;
    /** Pads a team that is added must find, or the arena goes without it. */
    static final int LEAST = 8;
    private static final int APART = 2;

    private final Plan plan;
    private final List<Cell> floor;
    private final Set<Cell> taken = new HashSet<>();
    private final Map<String, List<Cell>> pads = new LinkedHashMap<>();
    private final Map<String, Cell> entries = new LinkedHashMap<>();

    private StartPads(Plan plan) {
        this.plan = plan;
        plan.teams().forEach((name, team) -> {
            pads.put(name, new ArrayList<>(team.pads()));
            entries.put(name, team.entry());
            taken.addAll(team.pads());
        });
        this.floor = floor(plan);
    }

    /** {@code plan} with every team there is room for, taking {@code perTeam} players each. */
    static Plan fill(Plan plan, int perTeam) {
        return new StartPads(plan).filled(perTeam);
    }

    private Plan filled(int perTeam) {
        for (String name : PlanLimits.TEAM_NAMES) {
            if (pads.containsKey(name)) continue;
            Cell base = farthest();
            if (base == null) break;
            pads.put(name, new ArrayList<>(List.of(base)));
            taken.add(base);
        }
        grow(LEAST, APART);
        grow(LEAST, 1);
        grow(PADS, APART);
        // a floor too small for them all: the teams added last go, and leave their room to the others
        List<String> added = pads.keySet().stream().filter(name -> !plan.teams().containsKey(name)).toList();
        for (String name : added.reversed()) if (pads.get(name).size() < LEAST) taken.removeAll(pads.remove(name));
        grow(LEAST, 1);

        Map<String, Plan.Team> teams = new LinkedHashMap<>();
        pads.forEach((name, cells) -> teams.put(name, new Plan.Team(List.copyOf(cells), entry(name, cells.getFirst()))));
        return new Plan(plan.schema(), plan.name(), plan.size(), plan.fills(), teams, plan.mobSpawns(), plan.spectator(),
                new Plan.Capacity(teams.size(), perTeam, plan.capacity().mobs()), plan.description());
    }

    /** The floor someone can start on: dry, walkable from the drawn pads, clear of the mobs' spawns, open to a ravager when mobs come. */
    private static List<Cell> floor(Plan plan) {
        Grid grid = Grid.of(plan);
        Cell first = plan.teams().values().iterator().next().pads().getFirst();
        Set<Cell> ravager = ravagerFloor(plan, grid);
        List<Cell> out = new ArrayList<>();
        for (Cell c : Reach.flood(grid, Walker.PLAYER, first)) {
            if (!grid.isSolid(c.x(), c.y() - 1, c.z()) || "water".equals(grid.base(c.x(), c.y(), c.z()))) continue;
            if (nearestSpawn(plan, c) < PlanLimits.MIN_SPAWN_DISTANCE) continue;
            if (plan.mobSpawns().isEmpty() || ravager.contains(c)) out.add(c);
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    private static double nearestSpawn(Plan plan, Cell c) {
        return plan.mobSpawns().stream().mapToDouble(s -> flat(s, c)).min().orElse(Double.MAX_VALUE);
    }

    /** The cells a ravager's two-wide body covers on its way from the mob spawns. */
    private static Set<Cell> ravagerFloor(Plan plan, Grid grid) {
        List<Cell> starts = new ArrayList<>();
        for (Cell s : plan.mobSpawns())
            for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) starts.add(new Cell(s.x() - a, s.y(), s.z() - b));
        Set<Cell> out = new HashSet<>();
        for (Cell c : Reach.flood(grid, Walker.RAVAGER, starts.toArray(Cell[]::new)))
            for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) out.add(new Cell(c.x() + a, c.y(), c.z() + b));
        return out;
    }

    private static double flat(Cell a, Cell b) { return Math.hypot(a.x() - b.x(), a.z() - b.z()); }

    /** The free cell with the most room to the nearest pad of any team. */
    private Cell farthest() {
        Cell best = null;
        double most = 0;
        for (Cell c : floor) {
            double room = taken.stream().mapToDouble(pad -> flat(pad, c)).min().orElse(0);
            if (room > most) {
                most = room;
                best = c;
            }
        }
        return best;
    }

    /** One pad at a time to each team in turn, the free cell nearest its base, until each has {@code want} or finds none. */
    private void grow(int want, int apart) {
        boolean more = true;
        while (more) {
            more = false;
            for (var team : pads.entrySet()) {
                if (team.getValue().size() >= want) continue;
                Cell next = nearest(team.getKey(), apart);
                if (next == null) continue;
                team.getValue().add(next);
                taken.add(next);
                more = true;
            }
        }
    }

    /** The free cell nearest {@code team}'s base that is nearer to it than to any other base, or null. */
    private Cell nearest(String team, int apart) {
        Cell base = pads.get(team).getFirst(), best = null;
        double least = Double.MAX_VALUE;
        for (Cell c : floor) {
            double far = away(base, c);
            if (far >= least || !free(c, apart)) continue;
            if (pads.values().stream().anyMatch(other -> away(other.getFirst(), c) < far)) continue;
            least = far;
            best = c;
        }
        return best;
    }

    /** How far {@code c} is from a base; another storey counts for more than the same way along the floor. */
    private static double away(Cell base, Cell c) { return flat(base, c) + 3 * Math.abs(base.y() - c.y()); }

    private boolean free(Cell c, int apart) {
        for (Cell pad : taken)
            if (Math.abs(pad.x() - c.x()) < apart && Math.abs(pad.z() - c.z()) < apart && Math.abs(pad.y() - c.y()) < 3) return false;
        return true;
    }

    /** A drawn team keeps its entry; one added comes in at its base. */
    private Cell entry(String team, Cell base) {
        Cell drawn = entries.get(team);
        return drawn == null ? base : drawn;
    }
}
