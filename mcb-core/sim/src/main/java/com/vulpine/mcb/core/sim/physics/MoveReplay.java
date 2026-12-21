package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.core.body.MoveScript;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Records and replays {@link MoveScript}s through {@link PlayerPhysics}. A replay feeds the held columns to the
 * simulated body and compares what it does with the rows' observed state, naming the first tick that differs
 * beyond the tolerance (and how far the worst tick was off, so a near miss is still visible).
 */
public final class MoveReplay {
    private MoveReplay() {}

    /** How far the simulator may be from a recording before a tick counts as different, in blocks and blocks per tick. */
    public record Tolerance(double position, double velocity) {
        public static final Tolerance EXACT = new Tolerance(1e-9, 1e-9);
    }

    /** One value that differs: the tick, the field, what the recording has and what the simulator did. */
    public record Diff(int tick, String field, String recorded, String simulated) {
        @Override
        public String toString() {
            return "tick " + tick + " " + field + ": recorded " + recorded + ", simulated " + simulated;
        }
    }

    /** {@code first} is null when no tick differs; the maxima run over every tick that has observed state. */
    public record Report(int ticks, Diff first, double maxPosition, double maxVelocity, List<Diff> all) {}

    /** The simulator's own run of these controls, as a script with observed state. */
    public static MoveScript record(MoveScript.Header header, List<MoveScript.Held> controls) {
        var body = start(header);
        var rows = new ArrayList<MoveScript.Row>();
        for (int i = 0; i < controls.size(); i++) {
            step(body, controls.get(i));
            rows.add(new MoveScript.Row(i, controls.get(i), seen(body)));
        }
        return new MoveScript(header, rows);
    }

    public static Report replay(MoveScript script, Tolerance tolerance) {
        var body = start(script.header());
        var all = new ArrayList<Diff>();
        double maxPosition = 0, maxVelocity = 0;
        for (var row : script.rows()) {
            step(body, row.held());
            var seen = row.seen();
            if (seen == null) continue;
            maxPosition = Math.max(maxPosition, compare(row.tick(), "x", seen.x(), body.x(), tolerance.position(), all));
            maxPosition = Math.max(maxPosition, compare(row.tick(), "y", seen.y(), body.y(), tolerance.position(), all));
            maxPosition = Math.max(maxPosition, compare(row.tick(), "z", seen.z(), body.z(), tolerance.position(), all));
            maxVelocity = Math.max(maxVelocity, compare(row.tick(), "vx", seen.vx(), body.vx(), tolerance.velocity(), all));
            maxVelocity = Math.max(maxVelocity, compare(row.tick(), "vy", seen.vy(), body.vy(), tolerance.velocity(), all));
            maxVelocity = Math.max(maxVelocity, compare(row.tick(), "vz", seen.vz(), body.vz(), tolerance.velocity(), all));
            flag(row.tick(), "onGround", seen.onGround(), body.onGround(), all);
            flag(row.tick(), "sprinting", seen.sprinting(), body.sprinting(), all);
            if (seen.frozen() != null && seen.frozen() != body.powderSnow().ticksFrozen()) {
                all.add(new Diff(row.tick(), "frozen", String.valueOf(seen.frozen()), String.valueOf(body.powderSnow().ticksFrozen())));
            }
            if (seen.pose() != null && !seen.pose().equals(body.pose())) {
                all.add(new Diff(row.tick(), "pose", seen.pose(), body.pose()));
            }
        }
        all.sort((a, b) -> Integer.compare(a.tick(), b.tick()));
        return new Report(script.rows().size(), all.isEmpty() ? null : all.get(0), maxPosition, maxVelocity, List.copyOf(all));
    }

    private static double compare(int tick, String field, double recorded, double simulated, double tolerance, List<Diff> out) {
        double off = Math.abs(recorded - simulated);
        if (off > tolerance) out.add(new Diff(tick, field, String.valueOf(recorded), String.valueOf(simulated)));
        return off;
    }

    private static void flag(int tick, String field, boolean recorded, boolean simulated, List<Diff> out) {
        if (recorded != simulated) out.add(new Diff(tick, field, String.valueOf(recorded), String.valueOf(simulated)));
    }

    /** {@code replay <script.jsonl> [position-tolerance velocity-tolerance]}: prints every tick that differs, then the maxima. */
    public static void main(String[] args) throws java.io.IOException {
        if (args.length < 1) throw new IllegalArgumentException("usage: replay <script.jsonl> [position velocity]");
        MoveScript script;
        try (var in = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of(args[0]))) {
            script = MoveScript.read(in);
        }
        var tolerance = args.length >= 3 ? new Tolerance(Double.parseDouble(args[1]), Double.parseDouble(args[2])) : new Tolerance(1e-3, 1e-3);
        var report = replay(script, tolerance);
        for (var diff : report.all()) System.out.println(diff);
        System.out.printf("REPLAY %s ticks=%d diffs=%d maxPosition=%.6f maxVelocity=%.6f first=%s%n", args[0], report.ticks(),
                report.all().size(), report.maxPosition(), report.maxVelocity(), report.first() == null ? "none" : "tick " + report.first().tick());
    }

    private static PlayerPhysics start(MoveScript.Header header) {
        var cells = new HashMap<Cell, String>();
        for (var f : header.world() == null ? List.<MoveScript.Fill>of() : header.world()) {
            String state = BlockState.canonical(f.state());
            for (int x = Math.min(f.x1(), f.x2()); x <= Math.max(f.x1(), f.x2()); x++)
                for (int y = Math.min(f.y1(), f.y2()); y <= Math.max(f.y1(), f.y2()); y++)
                    for (int z = Math.min(f.z1(), f.z2()); z <= Math.max(f.z1(), f.z2()); z++)
                        cells.put(new Cell(x, y, z), state);
        }
        Map<Cell, String> world = cells;
        var terrain = new PhysicsWorld(c -> world.getOrDefault(c, BlockState.AIR), ShapeTable.vanilla(), BlockTable.vanilla());
        var s = header.start();
        var body = new PlayerPhysics(terrain, s.x(), s.y(), s.z());
        body.yaw(s.yaw());
        body.velocity(s.vx(), s.vy(), s.vz());
        var gear = header.gear();
        if (gear != null) {
            body.powderSnow().leatherBoots(gear.leatherBoots());
            body.powderSnow().ticksFrozen(gear.ticksFrozen());
        }
        return body;
    }

    private static void step(PlayerPhysics body, MoveScript.Held held) {
        if (held.strafe() != 0) throw new IllegalArgumentException("the simulated body cannot strafe yet (strafe " + held.strafe() + ")");
        body.using(held.use());
        body.tick(new Controls(held.forward(), held.turn(), held.jump(), held.sprint(), held.sneak()));
    }

    private static MoveScript.Seen seen(PlayerPhysics b) {
        return new MoveScript.Seen(b.x(), b.y(), b.z(), b.vx(), b.vy(), b.vz(), b.onGround(), b.pose(), b.sprinting(), b.powderSnow().ticksFrozen());
    }
}
