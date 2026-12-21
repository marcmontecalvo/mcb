package com.vulpine.mcb.body;

import com.google.gson.JsonParser;
import com.vulpine.mcb.arena.ArenaBots;
import com.vulpine.mcb.core.arena.series.Field;
import com.vulpine.mcb.core.combat.TeamBook;
import com.vulpine.mcb.core.companion.AttackJob;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** The held bodies as an arena series sends them into a match: their attack jobs and the team book. Server thread. */
final class SeriesBots implements ArenaBots {
    private final Function<String, BodyRuntime> named;
    private final ServerJobs jobs;
    private final TeamBook teams;

    /** @param named the held body of that name in any case, or null */
    SeriesBots(Function<String, BodyRuntime> named, ServerJobs jobs, TeamBook teams) {
        this.named = named;
        this.jobs = jobs;
        this.teams = teams;
    }

    @Override
    public Field.Bot body(String name) {
        var body = named.apply(name);
        if (body == null) return null;
        var player = body.player();
        return new Field.Bot(body.ready() && !player.isDeadOrDying(), jobs.jobOf(body.bodyId()).isPresent(),
                player == null ? 0 : player.getHealth());
    }

    @Override
    public String attack(String name, String arena) {
        var body = named.apply(name);
        if (body == null) throw new Field.Refused("not_found: no bot named " + name);
        String id = "arena-" + UUID.randomUUID();
        begin(jobs, id, body.bodyId(), arena);
        return id;
    }

    static void begin(ServerJobs jobs, String id, String bodyId, String arena) {
        refusing(() -> jobs.begin(Map.of("job_id", id, "kind", AttackJob.KIND, "bodies", List.of(bodyId), "replace", true,
                "target", Map.of("arena", arena))));
    }

    @Override
    public Field.Job job(String id) {
        var snapshot = jobs.snapshotJson(id);
        return snapshot == null ? null : Field.Job.of(JsonParser.parseString(snapshot).getAsJsonObject());
    }

    @Override
    public void halt(String name) {
        var body = named.apply(name);
        if (body != null) jobs.stop(body.bodyId(), "arena_match_over");
    }

    @Override
    public void team(Field.Side side) {
        refusing(() -> teams.set(side.teams(), side.arena(), side.mode(), side.matchId(), side.solo(), side.roles()));
    }

    @Override public void disband(String matchId) { teams.clear(matchId); }

    /** The jobs' and the team book's "code: detail" refusals as the series knows them. */
    private static void refusing(Runnable call) {
        try {
            call.run();
        } catch (IllegalArgumentException | IllegalStateException refused) {
            throw new Field.Refused(refused.getMessage());
        }
    }
}
