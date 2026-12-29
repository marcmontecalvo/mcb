package com.vulpine.mcb.arena;

import com.vulpine.mcb.core.arena.standings.Palette;
import com.vulpine.mcb.core.arena.standings.Stat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The arena runtime's rules without Minecraft (checked by ArenaLogicTest): which items an arena refuses, which spawns
 * count as made by a wave mob, the wave clock, team assignment and results, spawn order, and small helpers. The
 * runtime (ArenaRuntime, ArenaMatch) feeds these the world's facts and acts on the answers.
 */
public final class ArenaLogic {
    private ArenaLogic() {}

    /** The ops the arena runtime owns. */
    public static final Set<String> OPS = Set.of("arena_build", "arena_plan", "arena_remove", "arena_list", "arena_status", "arena_start",
            "arena_stop", "arena_spawn", "arena_op", "arena_kit", "arena_lobby", "arena_kits", "arena_series");

    public static boolean isOperationName(String op) { return OPS.contains(op); }

    /**
     * The arena protocol, reported by arena_list so the lab can refuse a mismatch before a
     * match starts (mclab.arena.client.PROTOCOL; a test keeps the two equal). Raise it
     * whenever an op is added or a request gains or changes a field. 1: no report.
     * 2: arena_board, arena_say and arena_start's series. 3: arena_recap (the series table) in place of arena_say.
     * 4: arena_start's keep_inventory (arena deaths never drop; keep_inventory keeps what they carry across death).
     * 5: arena_start's respawn_mode, respawn_count and respawn_delay_ticks (PvP respawns).
     * 6: arena_start's team_mobs and team_mob_kits (counted allied mob groups in teams mode).
     * 7: arena_lobby_view (the lobby's game menu, signs and floating board).
     * 8: arena_lobby_view's strip (match gear taken back in the lobby) and actionbar.
     * 9: a wave's mob_cap (wave mobs alive at once, in place of the arena's capacity).
     * 10: arena_plan (a design's plan and problems), arena_build's design, params and at (a plan file is checked by the
     * same validator), and the lobby built at spawn when the arena server starts.
     * 11: arena_kits (the kit library and its checks); arena_start and arena_kit take kits and roles, and the match
     * status and events report the kit assignment.
     * 12: arena_start's series is {id, match, of}: the mod keeps the series record, draws its board between matches and its
     * standings at the end, and reports it in arena_status and match-end events; arena_recap is gone; arena_board takes sections.
     * 13: arena_lobby_view takes the lobby's state, which the mod draws the menus, signs, floating board and sidebar from, and
     * the answers to it (show, close, actionbar, saved), in place of the drawn text; arena_board is gone.
     * 14: arena_lobby (the companion host's reports and results, the lobby's state, an operator's actions): the lobby lives
     * in the mod, which answers players itself and says arena_lobby_wanted when there is work; arena_lobby_view is gone.
     * 15: arena_series (a series of matches played by the mod: ready wait, kits, starts and the bots' attack jobs), and
     * arena_series_match, said when the match being played changes (arena_series {do: hunting} reads it).
     * 16: a lobby match is the mod's from its settings to its results: arena_lobby loses complete, fail and the fleet
     * report's match.
     */
    public static final int PROTOCOL = 16;

    /** What happens to a player's inventory when they die. */
    public enum DeathInventory { DROP, CLEAR, KEEP }

    /**
     * A player dying inside a registered arena (or in a running match) never drops items or experience onto the floor:
     * a match with {@code keepInventory} keeps what they carry across death; every other arena death clears their
     * inventory so nothing litters the floor and they respawn empty-handed. Outside every arena and match, vanilla applies.
     */
    public static DeathInventory onPlayerDeath(boolean inArena, boolean inMatch, boolean keepInventory) {
        if (inMatch && keepInventory) return DeathInventory.KEEP;
        return inArena || inMatch ? DeathInventory.CLEAR : DeathInventory.DROP;
    }

    /**
     * Whether a joining (or bedless respawning) player starts exactly at the world spawn, given the state of the arena
     * holding it (null for none). Outside adventure mode the game lifts them to the top block above the spawn, which
     * in the arena server's void world is the lobby's roof; inside a built arena the spawn was put there on purpose.
     */
    public static boolean keepsSpawnExact(String arenaState) { return "built".equals(arenaState); }

    /**
     * A match never takes, kits or heals a player on the death screen: healed, the game takes them for alive and
     * ignores their respawn click; sent to a pad, their team is out before the match begins. The caller waits for
     * them to respawn ({@code /mcb ready} again) instead.
     */
    public static void requireAlive(String name, boolean dead) {
        if (dead) throw new ArenaFail("participant_dead", name + " is dead: wait for them to respawn");
    }

    /** How a participant leaves a finished match that has an exit. */
    public enum WayOut { STAY, EXIT, PAD, RESPAWN }

    /**
     * Nobody is left on the death screen when a match ends: its results would open over it, and the next match would
     * wait for a click the player no longer sees. A dead bot rejoins by itself; the lobby's bots stand on its pads.
     */
    public static WayOut wayOut(boolean inArena, boolean dead, boolean bot, boolean lobby) {
        if (!inArena || (dead && bot)) return WayOut.STAY;
        if (dead) return WayOut.RESPAWN;
        return bot && lobby ? WayOut.PAD : WayOut.EXIT;
    }

    /**
     * Whether a player who steps out of a finished match leaves the kit it dealt behind: the lobby is no place for match
     * weapons. A match with {@code keepInventory} dealt none; what they carry is their own.
     */
    public static boolean handsInGear(WayOut way, boolean lobby, boolean keepInventory) {
        return way == WayOut.EXIT && lobby && !keepInventory;
    }

    /** Whether a hit on a player standing in {@code arena} (null for none) is refused: players do not hurt each other in the lobby. */
    public static boolean lobbyTruce(String arena, String lobby, boolean byPlayer, boolean self) {
        return byPlayer && !self && lobby.equals(arena);
    }

    /**
     * Leaving forfeits a match at once, so a person who joins inside {@code arena} (null for none) has no match there:
     * they would stand in it alone, in match gear, with no way to the lobby. Bots are placed by their host, and an
     * operator who builds or watches stays.
     */
    public static boolean strandedOnJoin(String arena, String lobby, boolean bot, boolean operating) {
        return arena != null && !arena.equals(lobby) && !bot && !operating;
    }

    /** An item used within this many blocks of an arena's bounds counts as used on it (a bucket's ray reaches). */
    public static final int INTERACT_MARGIN = 6;
    /** A derived spawn (a vex, a split slime) is credited to a wave mob this near. */
    public static final double DERIVED_RANGE = 32.0;

    // ---- protection

    /** Items an arena refuses to anyone: they place or remove fluid, start fire or grow plants. Block items are refused too (the runtime tests the item class). */
    public static boolean restrictedItem(String id) {
        if (id.equals("minecraft:milk_bucket")) return false;  // only drinks
        return id.endsWith("_bucket") || id.equals("minecraft:bucket") || id.equals("minecraft:flint_and_steel")
                || id.equals("minecraft:fire_charge") || id.equals("minecraft:bone_meal");
    }

    /** Items that put an entity into the world (a boat, a minecart, an armor stand, an end crystal): refused inside the bounds. */
    public static boolean entityItem(String id) {
        return id.endsWith("_boat") || id.endsWith("_raft") || id.endsWith("minecart") || id.equals("minecraft:armor_stand")
                || id.equals("minecraft:end_crystal");
    }

    // ---- who counts as made by a wave mob

    /** Which spawn reasons a child type may have, and which wave mob types may be its parent. */
    public record Rule(Set<String> reasons, Set<String> parents) {}

    private static final Set<String> ZOMBIES = Set.of("minecraft:zombie", "minecraft:husk", "minecraft:drowned", "minecraft:zombie_villager",
            "minecraft:frostbite");
    private static final Set<String> RAIDERS = Set.of("minecraft:pillager", "minecraft:vindicator", "minecraft:evoker",
            "minecraft:ravager", "minecraft:witch");
    private static final Map<String, List<Rule>> RULES = new LinkedHashMap<>();

    private static void rule(Set<String> children, Set<String> reasons, Set<String> parents) {
        for (var child : children) RULES.computeIfAbsent(child, c -> new ArrayList<>()).add(new Rule(reasons, parents));
    }

    static {
        rule(Set.of("minecraft:vex"), Set.of("MOB_SUMMONED"), Set.of("minecraft:evoker"));
        rule(ZOMBIES, Set.of("REINFORCEMENT"), ZOMBIES);
        rule(Set.of("minecraft:slime"), Set.of("TRIGGERED"), Set.of("minecraft:slime"));
        rule(Set.of("minecraft:magma_cube"), Set.of("TRIGGERED"), Set.of("minecraft:magma_cube"));
        rule(RAIDERS, Set.of("EVENT", "PATROL"), RAIDERS);
        rule(Set.of("minecraft:skeleton"), Set.of("JOCKEY"), Set.of("minecraft:spider"));
        rule(Set.of("minecraft:chicken"), Set.of("JOCKEY"), ZOMBIES);
    }

    /** The rules that let this child type be made by a wave mob, or null when none can. */
    public static List<Rule> rule(String child) { return RULES.get(child); }

    /** Whether a mob of this type, added for this spawn reason, may be the child of a wave mob of the parent type. */
    public static boolean derived(String reason, String child, String parent) {
        var rules = RULES.get(child);
        if (rules == null) return false;
        for (var r : rules) if (r.reasons().contains(reason) && r.parents().contains(parent)) return true;
        return false;
    }

    // ---- the wave clock

    public enum Kind { NONE, SPAWN, CLEARED, WON, LOST }

    /** What the clock asks for this tick: spawn wave {@code wave}, say it was cleared, or the match ended. */
    public record Step(Kind kind, int wave) {}

    private static final Step NOTHING = new Step(Kind.NONE, -1);

    private enum Phase { WAITING, ACTIVE, FINISHING, DONE }

    /**
     * The waves of a match in order (pure state machine, one {@link #tick} per server tick). Each wave waits its delay
     * from the match start or the clearing of the one before; it is cleared when no live mob of it is left; the last
     * clearing wins; no live participant loses at once, whatever the phase.
     */
    public static final class WaveClock {
        private final List<Integer> delays;
        private Phase phase = Phase.WAITING;
        private int index, remaining;

        public WaveClock(List<Integer> delays) {
            if (delays.isEmpty()) throw new ArenaFail("bad_request", "a match needs at least one wave");
            for (int d : delays) if (d < 0) throw new ArenaFail("bad_request", "a delay is never negative");
            this.delays = List.copyOf(delays);
            this.remaining = this.delays.get(0);
        }

        public int waves() { return delays.size(); }

        /** The wave being waited for or fought. */
        public int index() { return index; }

        /** Ticks until the next wave spawns while waiting, else 0. */
        public int nextIn() { return phase == Phase.WAITING ? remaining : 0; }

        public boolean finished() { return phase == Phase.DONE; }

        public boolean waiting() { return phase == Phase.WAITING; }

        public Step tick(int liveWaveMobs, boolean participantsAlive) {
            if (phase == Phase.DONE) return NOTHING;
            if (!participantsAlive) {
                phase = Phase.DONE;
                return new Step(Kind.LOST, index);
            }
            switch (phase) {
                case WAITING -> {
                    if (remaining > 0) remaining--;
                    if (remaining == 0) {
                        phase = Phase.ACTIVE;
                        return new Step(Kind.SPAWN, index);
                    }
                }
                case ACTIVE -> {
                    if (liveWaveMobs == 0) {
                        int cleared = index++;
                        if (index == delays.size()) phase = Phase.FINISHING;
                        else { phase = Phase.WAITING; remaining = delays.get(index); }
                        return new Step(Kind.CLEARED, cleared);
                    }
                }
                case FINISHING -> {
                    phase = Phase.DONE;
                    return new Step(Kind.WON, delays.size() - 1);
                }
                default -> { }
            }
            return NOTHING;
        }
    }

    // ---- spawning

    /**
     * A wave's mobs in spawn order, with at most {@code cap} wave mobs alive at once (the arena's {@code capacity.mobs}):
     * the cap comes when the wave starts and the rest as wave mobs fall, so a wave may be bigger than the arena holds.
     * Kinds take turns (a zombie, a skeleton, a zombie...), so a wave fed in parts stays mixed. Mobs a wave mob made
     * (vexes, reinforcements) count as alive too: they hold reinforcements back like any other wave mob.
     */
    public static final class WaveFeed {
        private final List<String> order = new ArrayList<>();
        private final int cap;
        private int next;

        public WaveFeed(Map<String, Integer> mobs, int cap) {
            if (cap < 1) throw new ArenaFail("over_capacity", "the arena takes no mobs");
            this.cap = cap;
            var left = new LinkedHashMap<>(mobs);
            while (!left.isEmpty()) {
                for (var it = left.entrySet().iterator(); it.hasNext(); ) {
                    var entry = it.next();
                    order.add(entry.getKey());
                    if (entry.getValue() <= 1) it.remove();
                    else entry.setValue(entry.getValue() - 1);
                }
            }
        }

        public int total() { return order.size(); }

        /** Mobs of the wave not spawned yet. */
        public int pending() { return order.size() - next; }

        /** The types to spawn now, with {@code alive} wave mobs alive: as many as the cap has room for. */
        public List<String> take(int alive) {
            int n = Math.min(Math.max(0, cap - alive), pending());
            var out = List.copyOf(order.subList(next, next + n));
            next += n;
            return out;
        }
    }

    /** Mob number {@code i} of a wave goes to this spawn marker: round robin. */
    public static int spawnMarker(int mobIndex, int markers) { return mobIndex % markers; }

    /** Cells to try, nearest first, when the marker itself has no room: the marker, then a ring and a step up. */
    public static List<int[]> searchOffsets() {
        var out = new ArrayList<int[]>();
        for (int dy = 0; dy <= 2; dy++) {
            for (int r = 0; r <= 2; r++) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) == r) out.add(new int[] {dx, dy, dz});
                    }
                }
            }
        }
        return out;
    }

    /** Far enough to see anyone in the arena from anywhere in it (the follow range attribute tops out at 2048). */
    public static double followRange(ArenaBox box) {
        double diagonal = Math.sqrt((double) (box.maxX() - box.minX() + 1) * (box.maxX() - box.minX() + 1)
                + (double) (box.maxY() - box.minY() + 1) * (box.maxY() - box.minY() + 1)
                + (double) (box.maxZ() - box.minZ() + 1) * (box.maxZ() - box.minZ() + 1));
        return Math.max(20.0, Math.min(2048.0, Math.ceil(diagonal) + 16.0));
    }

    /** The index of the closest live position to (x,y,z), or -1 when none is live. */
    public static int nearest(double x, double y, double z, double[][] positions, boolean[] live) {
        int best = -1;
        double bestSq = Double.MAX_VALUE;
        for (int i = 0; i < positions.length; i++) {
            if (!live[i]) continue;
            double dx = positions[i][0] - x, dy = positions[i][1] - y, dz = positions[i][2] - z;
            double sq = dx * dx + dy * dy + dz * dz;
            if (sq < bestSq) { bestSq = sq; best = i; }
        }
        return best;
    }

    // ---- teams

    /** Players dealt out round robin over the arena's teams, in plan order. */
    public static Map<String, List<String>> assignTeams(List<String> teams, List<String> participants) {
        if (teams.size() < 2) throw new ArenaFail("not_enough_teams", "the arena has " + teams.size() + " team marker(s)");
        if (participants.size() < 2) throw new ArenaFail("not_enough_participants", "a team match needs two or more players");
        var out = new LinkedHashMap<String, List<String>>();
        for (var team : teams) out.put(team, new ArrayList<>());
        for (int i = 0; i < participants.size(); i++) out.get(teams.get(i % teams.size())).add(participants.get(i));
        return out;
    }

    /** An explicit assignment checked against the arena: known teams, no one twice, two sides, a pad and a place for each. */
    public static void checkTeams(Map<String, List<String>> assignment, Set<String> arenaTeams, Map<String, Integer> pads, int perTeam) {
        checkTeams(assignment, arenaTeams, pads, perTeam, Map.of());
    }

    /**
     * An explicit team assignment checked alongside optional allied mob counts per team: known teams, no duplicate
     * players, enough pads/per-team slots for every player, and at least two active teams (players or allied mobs).
     */
    public static void checkTeams(Map<String, List<String>> assignment, Set<String> arenaTeams, Map<String, Integer> pads, int perTeam,
                                  Map<String, Integer> alliedCounts) {
        var seen = new LinkedHashSet<String>();
        var active = new LinkedHashSet<String>();
        for (var entry : assignment.entrySet()) {
            if (!arenaTeams.contains(entry.getKey())) throw new ArenaFail("unknown_team", entry.getKey());
            for (var player : entry.getValue()) if (!seen.add(player)) throw new ArenaFail("duplicate_participant", player);
            if (!entry.getValue().isEmpty()) active.add(entry.getKey());
        }
        if (alliedCounts != null) {
            for (var entry : alliedCounts.entrySet()) {
                if (!arenaTeams.contains(entry.getKey())) throw new ArenaFail("unknown_team", entry.getKey());
                if (entry.getValue() != null && entry.getValue() > 0) active.add(entry.getKey());
            }
        }
        if (active.size() < 2) throw new ArenaFail("not_enough_teams", "a match needs two teams with players");
        for (var entry : assignment.entrySet()) {
            int n = entry.getValue().size();
            if (n > 0 && pads.getOrDefault(entry.getKey(), 0) == 0) throw new ArenaFail("not_enough_pads", entry.getKey());
            if (n > perTeam) throw new ArenaFail("over_capacity", entry.getKey() + " has " + n + " players, the arena allows " + perTeam);
        }
    }

    /** A start pad: the team marker it belongs to and its index among that team's pads. */
    public record Pad(String team, int index) {}

    /**
     * Where a waves match's players start: every team's pads in plan order (they all fight the
     * waves on one side), and round again when there are more players than pads. `pads`: pad count per team in plan order; `capacity`: the most
     * players the arena takes.
     */
    public static List<Pad> wavePads(Map<String, Integer> pads, int players, int capacity) {
        if (players < 1) throw new ArenaFail("no_participants", "a waves match needs a player");
        if (players > capacity) throw new ArenaFail("over_capacity", players + " players, the arena allows " + capacity);
        var out = new ArrayList<Pad>();
        for (var entry : pads.entrySet())
            for (int i = 0; i < entry.getValue() && out.size() < players; i++) out.add(new Pad(entry.getKey(), i));
        if (out.isEmpty()) throw new ArenaFail("not_enough_pads", "the arena has no start pads");
        for (int i = 0; out.size() < players; i++) out.add(out.get(i));
        return out;
    }

    /** null while two or more teams have live members; else the one team left, or "" when none is (a draw). */
    public static String teamResult(Map<String, Integer> liveByTeam) {
        String last = "";
        int alive = 0;
        for (var entry : liveByTeam.entrySet()) {
            if (entry.getValue() > 0) { alive++; last = entry.getKey(); }
        }
        return alive >= 2 ? null : last;
    }

    /** A vanilla scoreboard team name for one arena's team: 12 characters, unique per arena and team. */
    public static String teamName(String arena, String team) {
        return String.format("mcb_%08x", (arena + "/" + team).hashCode());
    }

    /** The match's kill board (the sidebar objective): 13 characters, one per arena. */
    public static String objectiveName(String arena) { return String.format("mcbk_%08x", arena.hashCode()); }

    /** The sidebar board between matches: a series' standings on its arena, the lobby's state on the lobby. One per arena. */
    public static String seriesBoardName(String arena) { return String.format("mcbs_%08x", arena.hashCode()); }

    /** The score holder of a sidebar line. Clients leave out holders whose name starts with '#', so this must not. */
    public static String boardHolder(int line) { return String.format(Locale.ROOT, "line%02d", line); }

    // ---- the games

    /**
     * waves: everyone on one side against the mob waves (co-op). teams: team against team, the last team standing wins;
     * mob waves come too when the match has any. race: teams on their own pads race to kill the most wave mobs.
     */
    public static final Set<String> MODES = Set.of("waves", "teams", "race");

    /** Whether the game's players start on their own team's pads (else every pad is one side's). */
    public static boolean sided(String mode) { return Palette.sided(mode); }

    /** Whether participants may hurt each other: only team against team (and never a teammate: friendly fire is off). */
    public static boolean pvp(String mode) { return mode.equals("teams"); }

    /** How a match ended: won (by {@code winner} when teams play), else lost; {@code reason} says why when it is not plain. */
    public record Outcome(boolean won, String winner, String reason) {}

    /**
     * Whether the match ends this tick, and how; null plays on. {@code step}: the wave clock's answer this tick (null when the
     * match has no waves); {@code live}: each team's live participants; {@code kills}: each team's wave mob kills.
     */
    public static Outcome decide(String mode, Step step, Map<String, Integer> live, Map<String, Integer> kills) {
        var kind = step == null ? Kind.NONE : step.kind();
        switch (mode) {
            case "waves" -> {
                if (kind == Kind.WON) return new Outcome(true, null, null);
                if (kind == Kind.LOST) return new Outcome(false, null, "participants_down");
                return null;
            }
            case "teams" -> {
                var left = teamResult(live);
                if (left == null) return null;
                return left.isEmpty() ? new Outcome(false, null, "draw") : new Outcome(true, left, null);
            }
            case "race" -> {
                if (kind != Kind.WON && kind != Kind.LOST) return null;
                var best = raceWinner(kills);
                if (best.isEmpty()) return new Outcome(false, null, "draw");
                return new Outcome(true, best, kind == Kind.LOST ? "participants_down" : null);
            }
            default -> throw new ArenaFail("bad_request", "unknown game " + mode);
        }
    }

    /** The team with the most kills, or "" when the top is shared (none at all included). */
    public static String raceWinner(Map<String, Integer> kills) {
        String best = "";
        int top = -1;
        boolean shared = false;
        for (var entry : kills.entrySet()) {
            if (entry.getValue() > top) { top = entry.getValue(); best = entry.getKey(); shared = false; }
            else if (entry.getValue() == top) shared = true;
        }
        return shared || top <= 0 ? "" : best;
    }

    /**
     * What a hit cost: the health and absorption before it, less what is left. A death leaves nothing, whatever the
     * health says afterwards: Carpet's fake player sets its own back to 20 inside {@code die}, before the hit returns.
     */
    public static float healthLost(float before, float health, float absorption, boolean died) {
        return died ? before : Math.max(0f, before - Math.max(0f, health) - absorption);
    }

    /**
     * A match's tally: kills (wave mobs per participant, and so per team; in a team match, enemy players), downs, and the
     * health each participant took off enemies and wave mobs (dealt), lost (taken) and gave back to themselves and their
     * team (healing). {@code teamOf}: every participant's team, "" in co-op; {@code teams}: the teams in plan order.
     */
    public static final class Tally {
        private final Map<String, String> teamOf;
        private final List<String> teams;
        private final Map<String, Integer> mobs = new LinkedHashMap<>(), players = new LinkedHashMap<>(), deaths = new LinkedHashMap<>();
        private final Map<String, Double> dealt = new LinkedHashMap<>(), taken = new LinkedHashMap<>(), healing = new LinkedHashMap<>();

        public Tally(Map<String, String> teamOf, List<String> teams) {
            this.teamOf = new LinkedHashMap<>(teamOf);
            this.teams = List.copyOf(teams);
        }

        /** A wave mob killed by {@code killer}: counted when the killer is a participant. */
        public boolean mob(String killer) {
            if (killer == null || !teamOf.containsKey(killer)) return false;
            mobs.merge(killer, 1, Integer::sum);
            return true;
        }

        /** {@code victim} taken down by {@code killer}: counted only for an enemy on another team. */
        public boolean player(String killer, String victim) {
            if (killer == null || killer.equals(victim) || !teamOf.containsKey(killer) || !teamOf.containsKey(victim)) return false;
            String team = teamOf.get(killer);
            if (team.isEmpty() || team.equals(teamOf.get(victim))) return false;
            players.merge(killer, 1, Integer::sum);
            return true;
        }

        private boolean enemies(String a, String b) {
            String team = teamOf.get(a);
            return team != null && !team.isEmpty() && teamOf.containsKey(b) && !team.equals(teamOf.get(b));
        }

        /**
         * Health taken off {@code victim} (a participant's name, else null) by {@code attacker} (a participant's name, else
         * null or an outsider's): taken by a participant whoever hit; dealt by a participant only to a wave mob or an enemy.
         */
        public void hurt(String attacker, String victim, boolean waveMob, double amount) {
            if (amount <= 0) return;
            if (victim != null && teamOf.containsKey(victim)) taken.merge(victim, amount, Double::sum);
            if (attacker == null || !teamOf.containsKey(attacker) || attacker.equals(victim)) return;
            if (waveMob || (victim != null && enemies(attacker, victim))) dealt.merge(attacker, amount, Double::sum);
        }

        /**
         * Health given back to {@code target}: by {@code healer} (a participant's name, "" for anything else) when it threw
         * or drank the potion, else (null) by the target's own body (regeneration, food). Healing is credited to a
         * participant who healed themselves or a teammate, never an enemy.
         */
        public void healed(String healer, String target, double amount) {
            if (amount <= 0 || !teamOf.containsKey(target)) return;
            String by = healer == null ? target : healer;
            if (!teamOf.containsKey(by)) return;
            if (!by.equals(target) && !teamOf.get(by).equals(teamOf.get(target))) return;
            healing.merge(by, amount, Double::sum);
        }

        /** A participant went down (died). */
        public void down(String victim) { if (victim != null && teamOf.containsKey(victim)) deaths.merge(victim, 1, Integer::sum); }

        public int mobs(String name) { return mobs.getOrDefault(name, 0); }

        public int players(String name) { return players.getOrDefault(name, 0); }

        public int deaths(String name) { return deaths.getOrDefault(name, 0); }

        public double dealt(String name) { return dealt.getOrDefault(name, 0.0); }

        public double taken(String name) { return taken.getOrDefault(name, 0.0); }

        public double healing(String name) { return healing.getOrDefault(name, 0.0); }

        /** Every participant's line, in participant order. */
        public List<Stat> stats() {
            var out = new ArrayList<Stat>();
            teamOf.forEach((name, team) -> out.add(new Stat(name, team, mobs(name), players(name), deaths(name), dealt(name), taken(name),
                    healing(name))));
            return out;
        }

        /** What the kill board shows for a player: every kill. */
        public int score(String name) { return mobs(name) + players(name); }

        /** Each team's wave mob kills, every team in plan order (the race's count). */
        public Map<String, Integer> byTeam() {
            var out = new LinkedHashMap<String, Integer>();
            for (var team : teams) out.put(team, 0);
            mobs.forEach((name, n) -> { var team = teamOf.get(name); if (out.containsKey(team)) out.merge(team, n, Integer::sum); });
            return out;
        }

        /** Per participant, in order: kills (mobs, players), downs, health dealt, taken and healed, team (when there are teams). */
        public Map<String, Map<String, Object>> rows() {
            var out = new LinkedHashMap<String, Map<String, Object>>();
            teamOf.forEach((name, team) -> {
                var row = new LinkedHashMap<String, Object>();
                row.put("mobs", mobs(name));
                row.put("players", players(name));
                row.put("deaths", deaths(name));
                row.put("damage_dealt", Palette.tenth(dealt(name)));
                row.put("damage_taken", Palette.tenth(taken(name)));
                row.put("healing", Palette.tenth(healing(name)));
                if (!team.isEmpty()) row.put("team", team);
                out.put(name, row);
            });
            return out;
        }
    }

    // ---- tags and small helpers

    public static final String TAG_PREFIX = "mcb_arena:";

    public static String waveTag(String arena) { return TAG_PREFIX + arena; }

    /** The arena a wave tag names, or null for any other tag. */
    public static String arenaOfTag(String tag) {
        return tag.startsWith(TAG_PREFIX) && tag.length() > TAG_PREFIX.length() ? tag.substring(TAG_PREFIX.length()) : null;
    }

    public static int percent(long done, long total) { return total <= 0 ? 100 : (int) (done * 100 / total); }

    /** The bounds must sit inside the world's build height. */
    public static void checkHeight(ArenaBox box, int minY, int maxY) {
        if (box.minY() < minY || box.maxY() > maxY || Math.abs(box.minX()) > 29_999_000 || Math.abs(box.maxX()) > 29_999_000
                || Math.abs(box.minZ()) > 29_999_000 || Math.abs(box.maxZ()) > 29_999_000)
            throw new ArenaFail("out_of_world", "y " + box.minY() + ".." + box.maxY() + " must be inside " + minY + ".." + maxY
                    + " and the world border");
    }
}
