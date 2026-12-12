package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.job.JobStatus;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The script job kind over fake bodies: steps, failure, hold, leave, peek items and the watched box. */
public final class ScriptJobTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    /** A body that records its calls; actions settle at once (DONE, or FAILED for the chosen call) unless manual. */
    static final class FakeBody implements Body {
        final String id;
        boolean manual;
        String failVerb;
        int failAt;
        int cancels;
        Map<String, Integer> peekItems = Map.of();
        final List<String> calls = new ArrayList<>();
        final List<ActionHandle> handles = new ArrayList<>();
        private final Map<String, Integer> counts = new HashMap<>();
        private final Map<String, Integer> carried = new HashMap<>();

        FakeBody(String id) { this.id = id; }

        private Action act(String verb) {
            calls.add(verb);
            var h = new ActionHandle();
            handles.add(h);
            int n = counts.merge(verb, 1, Integer::sum);
            if (manual) return h;
            if (verb.equals(failVerb) && n == failAt) h.fail("blocked", "no");
            else h.done("", verb.equals("peek") ? peekItems : Map.of());
            return h;
        }

        @Override public String id() { return id; }
        @Override public Pose pose() { return new Pose(0, 0, 0, 0, 0, true); }
        @Override public boolean inWater() { return false; }
        @Override public Inventory inventory() { return new Inventory(new java.util.TreeMap<>(carried), 36 - carried.size(), Map.of()); }

        void give(String item, int n) { carried.merge(item, n, Integer::sum); }
        @Override public Vitals vitals() { return Vitals.FULL; }
        @Override public boolean busy() { return false; }
        @Override public Action goTo(Goal goal, WalkRules rules) { return act("goTo"); }
        @Override public Action breakBlock(Cell c, String tool) { return act("break"); }
        @Override public Action placeBlock(Cell c, String state) { return act("place"); }
        @Override public Action useBlock(Cell c, String item) { return act("use"); }
        @Override public Action container(Cell c, ContainerOp op, Map<String, Integer> items) { return act("peek"); }
        @Override public Action craft(String recipe, int times, Cell table) { return act("craft"); }
        @Override public Action furnace(Cell c, FurnaceOrder order) { return act("furnace"); }
        @Override public Action equip(String item) { return act("equip"); }
        @Override public Action fight(FightOrder order) { return act("fight"); }
        @Override public Action useEntity(String entity, String item) { return act("useEntity"); }
        @Override public Action drop(Map<String, Integer> items, Cell toward) { return act("drop"); }
        @Override public Action eat(String item) { return act("eat"); }
        @Override public Action drink(String potion) { return act("drink"); }
        @Override public Action throwPotion(String potion, String item, ThrowAt target) { return act("throwPotion"); }
        @Override public Action escape(EscapeOrder order) { return act("escape"); }
        @Override public Action wear() { return act("wear"); }
        @Override public void cancel() { cancels++; }
    }

    /** A context recording the watch a job asks for. */
    static final class FakeContext implements JobContext {
        final JobHub hub = new JobHub();
        Box box;
        WorldChanges feed;
        int watches;
        @Override public String dimension() { return "minecraft:overworld"; }
        @Override public WorldView world() { return c -> "minecraft:air"; }
        @Override public EntityView entities() { return (x, y, z, radius) -> List.of(); }
        @Override public DropView drops() { return (x, y, z, radius) -> List.of(); }
        @Override public WorldScan scan() { return query -> List.of(); }
        @Override public JobHub hub() { return hub; }
        @Override public void watch(Box b, WorldChanges changes) { box = b; feed = changes; watches++; }
    }

    private static Map<String, Object> step(String verb, int x, int y, int z) {
        var m = new LinkedHashMap<String, Object>();
        m.put("do", verb);
        m.put("pos", List.of((double) x, (double) y, (double) z));
        if (verb.equals("place")) m.put("state", "stone");
        return m;
    }

    private static ScriptJob create(Map<String, Object> payload, FakeContext ctx) {
        return ScriptJob.create(new JobRequest("j", "script", payload), ctx);
    }

    private static Map<String, Object> steps(Object... bodyAndSteps) {
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < bodyAndSteps.length; i += 2) out.put((String) bodyAndSteps[i], bodyAndSteps[i + 1]);
        return Map.of("steps", out);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> body(ScriptJob job, String id) {
        return (Map<String, Object>) ((Map<String, Object>) job.snapshot().get("bodies")).get(id);
    }

    private static void bad(Map<String, Object> payload, String field) {
        BadRequest.expect(() -> create(payload, new FakeContext()), field);
    }

    public static void main(String[] args) {
        // Parse errors.
        bad(steps("a", List.of(step("dig", 0, 0, 0))), "do");
        var badPos = step("break", 0, 0, 0);
        badPos.put("pos", List.of(1, 2));
        bad(steps("a", List.of(badPos)), "pos");
        var noState = step("place", 0, 0, 0);
        noState.remove("state");
        bad(steps("a", List.of(noState)), "state");
        var junkState = step("place", 0, 0, 0);
        junkState.put("state", "not a state[");
        bad(steps("a", List.of(junkState)), "state");
        var stateOnBreak = step("break", 0, 0, 0);
        stateOnBreak.put("state", "stone");
        bad(steps("a", List.of(stateOnBreak)), "state");
        bad(Map.of("hold", "yes"), "hold");
        bad(Map.of("watch", List.of(List.of(0, 0, 0))), "watch");
        bad(Map.of("watch", "box"), "watch");
        bad(Map.of("watch", List.of(List.of(0, 0, 0), List.of(1, 1))), "watch");
        bad(Map.of("steps", List.of()), "steps");
        bad(steps("a", "notalist"), "steps.a");

        // Two bodies: A succeeds, B's second step fails.
        var a = new FakeBody("a");
        var b = new FakeBody("b");
        b.failVerb = "break";
        b.failAt = 2;
        var job = create(steps("a", List.of(step("break", 1, 2, 3), step("place", 1, 2, 4)),
                "b", List.of(step("break", 5, 5, 5), step("break", 6, 6, 6))), new FakeContext());
        job.join(a);
        job.join(b);
        check(job.status() == JobStatus.RUNNING && job.kind().equals("script") && job.id().equals("j"), "running after join");
        job.tick(1);
        check(job.status() == JobStatus.FAILED, "a failed step fails the job");
        check(job.snapshot().get("why").equals("step_failed"), "why step_failed");
        check(body(job, "a").get("status").equals("DONE") && body(job, "a").get("done").equals(2L), "A finished both steps");
        check(body(job, "b").get("status").equals("FAILED") && body(job, "b").get("reason").equals("blocked"), "B failed with the step's reason");
        @SuppressWarnings("unchecked") var bResults = (List<Map<String, Object>>) body(job, "b").get("results");
        check(bResults.size() == 2 && bResults.get(0).get("status").equals("DONE") && bResults.get(1).get("status").equals("FAILED"), "per-body results");
        check(bResults.get(1).get("pos").equals(List.of(6, 6, 6)) && bResults.get(1).get("do").equals("break"), "a result names the step");
        check(a.calls.equals(List.of("goTo", "break", "goTo", "place")), "A walked then acted per step: " + a.calls);

        // All succeed.
        var c = new FakeBody("c");
        var ok = create(steps("c", List.of(step("break", 0, 0, 0))), new FakeContext());
        ok.join(c);
        ok.tick(1);
        check(ok.status() == JobStatus.DONE && ok.snapshot().get("why").equals(""), "all scripts succeed: DONE");
        ok.tick(2);
        check(ok.status() == JobStatus.DONE, "a finished job stays finished");

        // A body with no listed steps is done at once; an empty script job needs a finished script to be DONE.
        var idle = create(Map.of(), new FakeContext());
        idle.join(new FakeBody("d"));
        idle.tick(1);
        check(idle.status() == JobStatus.DONE, "a body with no steps is done at once");
        var empty = create(Map.of(), new FakeContext());
        empty.tick(1);
        check(empty.status() == JobStatus.FAILED && empty.snapshot().get("why").equals("no_workers"), "no bodies ever: no_workers");

        // Every body left before finishing: FAILED no_workers; leave cancels the running action.
        var m = new FakeBody("m");
        m.manual = true;
        var left = create(steps("m", List.of(step("break", 0, 0, 0))), new FakeContext());
        left.join(m);
        left.tick(1);
        check(m.calls.equals(List.of("goTo")) && left.status() == JobStatus.RUNNING, "a manual walk keeps the job running");
        left.leave("m");
        check(m.cancels == 1, "leave cancels the body's running action");
        check(body(left, "m").get("status").equals("LEFT"), "the body is LEFT");
        left.leave("m");
        left.leave("nobody");
        check(m.cancels == 1, "leaving twice or an unknown body does nothing");
        left.tick(2);
        check(left.status() == JobStatus.FAILED && left.snapshot().get("why").equals("no_workers"), "all bodies left: FAILED no_workers");

        // Hold: stays running after scripts end until cancel.
        var h = new FakeBody("h");
        var held = create(Map.of("hold", true, "steps", Map.of("h", List.of(step("break", 0, 0, 0)))), new FakeContext());
        held.join(h);
        held.tick(1);
        held.tick(2);
        check(held.status() == JobStatus.RUNNING && body(held, "h").get("status").equals("DONE"), "hold keeps the job running after the scripts end");
        held.cancel("stop");
        check(held.status() == JobStatus.CANCELLED && held.snapshot().get("why").equals("stop"), "cancel ends a held job");
        held.cancel("again");
        check(held.snapshot().get("why").equals("stop"), "cancelling twice keeps the first why");

        // Cancel of a running body cancels its sequence.
        var r = new FakeBody("r");
        r.manual = true;
        var running = create(steps("r", List.of(step("peek", 0, 0, 0))), new FakeContext());
        running.join(r);
        running.tick(1);
        running.cancel("x");
        check(r.cancels == 1 && body(running, "r").get("status").equals("CANCELLED"), "cancel cancels running bodies");

        // A body lent to the guard: its step is given up, nothing drives it, the finished steps stay, the job waits.
        var s = new FakeBody("s");
        s.manual = true;
        var lent = create(steps("s", List.of(step("break", 0, 0, 0), step("place", 1, 0, 0))), new FakeContext());
        lent.join(s);
        lent.tick(1);
        check(s.calls.equals(List.of("goTo")), "the first walk is under way");
        lent.suspend("s", "defending");
        check(s.cancels == 1 && body(lent, "s").get("status").equals("SUSPENDED"), "suspending gives the step up");
        lent.tick(2);
        lent.tick(3);
        check(s.calls.equals(List.of("goTo")) && lent.status() == JobStatus.RUNNING, "a suspended body is not driven and the job waits");
        lent.resume("s");
        lent.tick(4);
        check(body(lent, "s").get("status").equals("RUNNING") && s.calls.equals(List.of("goTo", "goTo")), "resumed: the step is planned again: " + s.calls);
        lent.suspend("s", "defending");
        lent.cancel("stop");
        check(body(lent, "s").get("status").equals("CANCELLED") && lent.status() == JobStatus.CANCELLED, "cancel reaches a suspended body");

        // Peek carries items.
        var p = new FakeBody("p");
        p.peekItems = Map.of("minecraft:stone", 3);
        var peek = create(steps("p", List.of(step("peek", 0, 0, 0))), new FakeContext());
        peek.join(p);
        peek.tick(1);
        @SuppressWarnings("unchecked") var pr = ((List<Map<String, Object>>) body(peek, "p").get("results")).get(0);
        check(pr.get("items").equals(Map.of("minecraft:stone", 3)), "a peek result carries items");
        check(!((Map<?, ?>) ((List<?>) body(ok, "c").get("results")).get(0)).containsKey("items"), "a break result does not");

        // Watch box: registered through the context; changes are kept up to the cap.
        var ctx = new FakeContext();
        var watched = create(Map.of("watch", List.of(List.of(4, 4, 4), List.of(0, 0, 0)), "hold", true), ctx);
        check(ctx.watches == 1 && ctx.box.equals(Box.of(new Cell(0, 0, 0), new Cell(4, 4, 4))), "the watch box registers through the context");
        ctx.feed.onChange(new Cell(1, 2, 3), "minecraft:air", "minecraft:stone");
        ctx.feed.onChange(new Cell(1, 2, 4), null, "minecraft:dirt");
        var first = (List<?>) watched.snapshot().get("changes");
        check(first.size() == 2 && first.get(0).equals(List.of(1, 2, 3, "minecraft:air", "minecraft:stone")), "a change appears in the snapshot");
        check(first.get(1).equals(List.of(1, 2, 4, "", "minecraft:dirt")), "an unloaded old state reads empty");
        for (int i = 0; i < ScriptJob.MAX_CHANGES + 5; i++) ctx.feed.onChange(new Cell(0, 0, 0), "a", "b");
        check(((List<?>) watched.snapshot().get("changes")).size() == ScriptJob.MAX_CHANGES, "changes are capped");
        check(watched.snapshot().get("changes_dropped").equals(7), "the rest is counted: " + watched.snapshot().get("changes_dropped"));
        check(create(Map.of(), new FakeContext()).snapshot().get("changes_dropped").equals(0), "no watch: nothing dropped");

        System.out.println("ScriptJobTest ok (" + checks + " checks)");
    }
}
