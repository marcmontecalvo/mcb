package com.vulpine.mcb.core.combat;

import static com.vulpine.mcb.core.job.JobPayload.bad;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Who is on which team, what each team's bots are going for, and the directive each bot holds. Every team has its
 * own blackboard (plan, claims, messages), so opposing teams never see each other's. One book serves the whole
 * server; it is thread-safe. Members are matched by name in any case. Claims are timed in server ticks, wall-clock
 * times (plan, strategy, messages, directives) in milliseconds from the clock given to the constructor.
 *
 * <p>Besides the squad of the fight (slice 3 of the combat port) a team keeps {@code roles}, a {@code strategy} and
 * whether it plays {@code solo}: those are read by the Java fight rules, not by Python.
 */
public final class TeamBook {
    /** A claim older than this many ticks (15 s) no longer guides a teammate. */
    public static final int CLAIM_TTL_TICKS = 300;

    public static final int MESSAGE_LIMIT = 40;
    public static final List<String> STRATEGY_MODES = List.of("stack", "spread", "kite");
    public static final List<String> ROLES = List.of("vanguard", "striker", "medic");

    /** What one bot is going for, as of {@code tick}. */
    public record Claim(String targetUuid, String targetLabel, String arena, long tick) {}

    private static final class Team {
        final String name;
        final List<String> members;
        boolean solo;
        String plan;
        String planBy;
        long planAt;
        final Map<String, String> roles = new LinkedHashMap<>(); // lower-case member -> role
        Map<String, Object> strategy;
        final Map<String, Claim> claims = new LinkedHashMap<>(); // lower-case member -> claim
        final Deque<Map<String, Object>> messages = new ArrayDeque<>();

        Team(String name, List<String> members) {
            this.name = name;
            this.members = members;
        }
    }

    private final LongSupplier clockMs;
    private final Map<String, Team> teams = new LinkedHashMap<>();
    private final Map<String, String> memberTeam = new HashMap<>(); // lower-case member -> team name
    private final Map<String, Directive> directives = new HashMap<>(); // lower-case bot -> directive
    private String arena;
    private String mode;
    private String matchId;

    public TeamBook(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    public long nowMs() {
        return clockMs.getAsLong();
    }

    private static String lower(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    // -- teams ---------------------------------------------------------------------------------------------------

    /**
     * Replaces every team. {@code solo} names the teams whose bots fight each on its own (the control side of an
     * A/B series); {@code roles} maps member names to a role of {@link #ROLES}, any case. A new match starts clean: every
     * bot's order ends. Returns the snapshot of all teams at tick 0.
     *
     * @throws IllegalArgumentException {@code bad_request}: no teams, a blank team or member, a member on two teams, a
     *     team without members, a solo that is no team, a role for someone on no team, or an unknown role
     */
    public Map<String, Object> set(
            Map<String, List<String>> teamMembers,
            String arena,
            String mode,
            String matchId,
            List<String> solo,
            Map<String, String> roles) {
        if (teamMembers == null || teamMembers.isEmpty()) throw bad("teams");
        Map<String, Team> built = new LinkedHashMap<>();
        Map<String, String> index = new HashMap<>();
        for (Map.Entry<String, List<String>> e : teamMembers.entrySet()) {
            String team = e.getKey() == null ? "" : e.getKey().strip();
            if (team.isEmpty()) throw bad("team name");
            List<String> clean = new ArrayList<>();
            for (String raw : e.getValue() == null ? List.<String>of() : e.getValue()) {
                String name = raw == null ? "" : raw.strip();
                if (name.isEmpty()) throw bad("team " + team + " has an invalid member name");
                if (index.put(lower(name), team) != null) throw bad(name + " cannot belong to more than one team");
                clean.add(name);
            }
            if (clean.isEmpty()) throw bad("team " + team + " must have at least one member");
            built.put(team, new Team(team, List.copyOf(clean)));
        }
        for (String raw : solo == null ? List.<String>of() : solo) {
            Team t = built.get(raw == null ? "" : raw.strip());
            if (t == null) throw bad("solo names " + raw + ", which is not a team");
            t.solo = true;
        }
        for (Map.Entry<String, String> e : (roles == null ? Map.<String, String>of() : roles).entrySet()) {
            String key = lower(e.getKey()).strip();
            String role = lower(e.getValue()).strip();
            if (!index.containsKey(key)) throw bad("roles name " + e.getKey() + ", who is on no team");
            if (!ROLES.contains(role)) throw bad("role " + e.getValue() + " is not one of " + String.join(", ", ROLES));
            built.get(index.get(key)).roles.put(key, role);
        }
        synchronized (this) {
            teams.clear();
            teams.putAll(built);
            memberTeam.clear();
            memberTeam.putAll(index);
            directives.clear();
            this.arena = arena;
            this.mode = mode;
            this.matchId = matchId;
            return snapshotAllLocked(0);
        }
    }

    /**
     * Clears every team; with a {@code matchId} only that match's, so a match ending never clears another's nor teams
     * set outside any match. The orders end with the teams. False when nothing was cleared.
     */
    public synchronized boolean clear(String matchId) {
        if (matchId != null && !matchId.equals(this.matchId)) return false;
        teams.clear();
        memberTeam.clear();
        directives.clear();
        arena = null;
        mode = null;
        this.matchId = null;
        return true;
    }

    public synchronized boolean active() {
        return !teams.isEmpty();
    }

    public synchronized List<String> names() {
        return List.copyOf(teams.keySet());
    }

    public synchronized Map<String, Object> metadata() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("arena", arena);
        m.put("mode", mode);
        m.put("match_id", matchId);
        return m;
    }

    public synchronized String teamOf(String name) {
        return name == null || name.isEmpty() ? null : memberTeam.get(lower(name));
    }

    public synchronized boolean sameTeam(String a, String b) {
        String ta = teamOf(a);
        return ta != null && ta.equals(teamOf(b));
    }

    public synchronized List<String> teammatesOf(String name, boolean includeSelf) {
        String team = teamOf(name);
        if (team == null) return List.of();
        String me = lower(name);
        List<String> out = new ArrayList<>();
        for (String m : teams.get(team).members) if (includeSelf || !lower(m).equals(me)) out.add(m);
        return out;
    }

    public synchronized List<String> enemiesOf(String name) {
        String team = teamOf(name);
        if (team == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Team t : teams.values()) if (!t.name.equals(team)) out.addAll(t.members);
        return out;
    }

    public synchronized List<String> membersOf(String team) {
        Team t = teams.get(team);
        return t == null ? List.of() : t.members;
    }

    public synchronized boolean solo(String team) {
        Team t = teams.get(team);
        return t != null && t.solo;
    }

    /** The roles of {@code team}: lower-case member name to role. */
    public synchronized Map<String, String> roles(String team) {
        Team t = teams.get(team);
        return t == null ? Map.of() : Map.copyOf(t.roles);
    }

    /** What the book says to {@code bot}'s squad; null for a bot on no team, or on one that plays solo. */
    public synchronized Squad.Brief brief(String bot, long tick) {
        String team = teamOf(bot);
        Team t = team == null ? null : teams.get(team);
        if (t == null || t.solo) return null;
        Map<String, Object> plan = t.strategy == null ? Map.of() : t.strategy;
        return new Squad.Brief(Map.copyOf(t.roles), (String) plan.get("mode"), (String) plan.get("focus"),
                (String) plan.get("leader"), claimsFor(bot, tick));
    }

    // -- claims ----------------------------------------------------------------------------------------------------

    /** Records what {@code bot} is going for; a null {@code targetUuid} releases it. Nothing for a bot on no team. */
    public synchronized void claim(String bot, String targetUuid, String targetLabel, String arena, long tick) {
        if (targetUuid == null || targetUuid.isEmpty()) {
            release(bot);
            return;
        }
        String team = teamOf(bot);
        if (team != null) teams.get(team).claims.put(lower(bot), new Claim(targetUuid, targetLabel, arena, tick));
    }

    public synchronized void release(String bot) {
        String team = teamOf(bot);
        if (team != null) teams.get(team).claims.remove(lower(bot));
    }

    /** The other bots of {@code bot}'s team with a live target: member name to target uuid. */
    public synchronized Map<String, String> claimsFor(String bot, long tick) {
        String team = teamOf(bot);
        if (team == null) return Map.of();
        Team t = teams.get(team);
        String me = lower(bot);
        Map<String, String> out = new LinkedHashMap<>();
        for (String member : t.members) {
            Claim c = t.claims.get(lower(member));
            if (c != null && !lower(member).equals(me) && tick - c.tick() <= CLAIM_TTL_TICKS) {
                out.put(member, c.targetUuid());
            }
        }
        return out;
    }

    // -- plan, strategy, messages ---------------------------------------------------------------------------

    /**
     * Sets {@code team}'s strategy: {@code mode} of {@link #STRATEGY_MODES}, {@code focus} a mob type the squad goes
     * for first (a bare name gets {@code minecraft:}), {@code leader} a member the squad forms on. Returns the record.
     *
     * @throws IllegalArgumentException {@code bad_request} for a bad mode or a leader off the team;
     *     {@code not_found: team} for an unknown team
     */
    public synchronized Map<String, Object> strategy(String team, String mode, String focus, String leader, String by) {
        if (mode == null || !STRATEGY_MODES.contains(mode)) {
            throw bad("strategy must be one of " + String.join(", ", STRATEGY_MODES) + ", not " + mode);
        }
        String kind = focus == null || focus.isBlank() ? null : focus.strip().toLowerCase(Locale.ROOT);
        if (kind != null && !kind.contains(":")) kind = "minecraft:" + kind;
        Team t = teams.get(team);
        if (t == null) throw new IllegalArgumentException("not_found: team " + team);
        String name = null;
        if (leader != null && !leader.isEmpty()) {
            for (String m : t.members) if (lower(m).equals(lower(leader))) name = m;
            if (name == null) throw bad("leader " + leader + " is not on team " + team);
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("mode", mode);
        record.put("focus", kind);
        record.put("leader", name);
        record.put("by", by);
        record.put("at", nowMs());
        t.strategy = record;
        return new LinkedHashMap<>(record);
    }

    /** The strategy set for {@code team}, or null. */
    public synchronized Map<String, Object> strategy(String team) {
        Team t = teams.get(team);
        return t == null || t.strategy == null ? null : new LinkedHashMap<>(t.strategy);
    }

    /** Sets the team's plan, whitespace collapsed; a blank text clears it. Unknown team: nothing. */
    public synchronized void plan(String team, String text, String by) {
        Team t = teams.get(team);
        if (t == null) return;
        String line = collapse(text);
        t.plan = line.isEmpty() ? null : line;
        t.planBy = by;
        t.planAt = nowMs();
    }

    /** Adds a line to the team's recent messages (the last {@link #MESSAGE_LIMIT}); blank lines are skipped. */
    public synchronized void note(String team, String sender, String text, String channel) {
        Team t = teams.get(team);
        String line = collapse(text);
        if (t == null || line.isEmpty()) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", nowMs());
        m.put("sender", sender);
        m.put("text", line);
        m.put("channel", channel == null ? "team" : channel);
        t.messages.addLast(m);
        while (t.messages.size() > MESSAGE_LIMIT) t.messages.removeFirst();
    }

    private static String collapse(String text) {
        return text == null ? "" : String.join(" ", text.strip().split("\\s+")).strip();
    }

    // -- directives ------------------------------------------------------------------------------------------------

    /** The bot's order; auto when it has none or it ran out. */
    public synchronized Directive directive(String bot) {
        Directive d = directives.get(lower(bot));
        return d == null || !d.active(nowMs()) ? Directive.AUTO : d;
    }

    /** Gives the bot an order; null or auto clears it. A directive does not depend on the bot being on a team. */
    public synchronized void direct(String bot, Directive directive) {
        if (directive == null || directive.mode() == Directive.Mode.AUTO) directives.remove(lower(bot));
        else directives.put(lower(bot), directive);
    }

    // -- snapshots -----------------------------------------------------------------------------------------------

    /** One team as the wire shows it, or null for an unknown team. */
    public synchronized Map<String, Object> snapshot(String team, long tick) {
        return snapshotLocked(team, tick);
    }

    /** The team {@code bot} is on, or the empty shape (team null) for anyone else. */
    public synchronized Map<String, Object> snapshotFor(String bot, long tick) {
        String team = teamOf(bot);
        if (team != null) return snapshotLocked(team, tick);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("team", null);
        m.put("arena", arena);
        m.put("mode", mode);
        m.put("match_id", matchId);
        m.put("members", List.of());
        m.put("plan", null);
        m.put("plan_by", null);
        m.put("solo", false);
        m.put("roles", Map.of());
        m.put("strategy", null);
        m.put("bot_states", Map.of());
        m.put("recent_messages", List.of());
        return m;
    }

    public synchronized Map<String, Object> snapshotAll(long tick) {
        return snapshotAllLocked(tick);
    }

    private Map<String, Object> snapshotAllLocked(long tick) {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("arena", arena);
        all.put("mode", mode);
        all.put("match_id", matchId);
        Map<String, Object> each = new LinkedHashMap<>();
        for (String name : teams.keySet()) each.put(name, snapshotLocked(name, tick));
        all.put("teams", each);
        return all;
    }

    private Map<String, Object> snapshotLocked(String team, long tick) {
        Team t = teams.get(team);
        if (t == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("team", t.name);
        m.put("arena", arena);
        m.put("mode", mode);
        m.put("match_id", matchId);
        m.put("members", t.members);
        m.put("plan", t.plan);
        m.put("plan_by", t.planBy);
        m.put("solo", t.solo);
        Map<String, Object> roles = new LinkedHashMap<>();
        Map<String, Object> states = new LinkedHashMap<>();
        for (String member : t.members) {
            String role = t.roles.get(lower(member));
            if (role != null) roles.put(member, role);
            Claim c = t.claims.get(lower(member));
            if (c != null && tick - c.tick() <= 4L * CLAIM_TTL_TICKS) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("bot_name", member);
                s.put("target_uuid", c.targetUuid());
                if (c.targetLabel() != null) s.put("target_label", c.targetLabel());
                if (c.arena() != null) s.put("arena", c.arena());
                s.put("tick", c.tick());
                states.put(member, s);
            }
        }
        m.put("roles", roles);
        m.put("strategy", t.strategy == null ? null : new LinkedHashMap<>(t.strategy));
        m.put("bot_states", states);
        List<Map<String, Object>> recent = new ArrayList<>();
        for (Map<String, Object> msg : t.messages) recent.add(new LinkedHashMap<>(msg));
        m.put("recent_messages", Collections.unmodifiableList(recent));
        return m;
    }
}
