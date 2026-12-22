package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.core.body.MoveScript;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.body.FallDamage;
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
        var use = new ItemUse(header.setup());
        var rows = new ArrayList<MoveScript.Row>();
        for (int i = 0; i < controls.size(); i++) {
            expire(body, header.setup(), i);
            step(body, controls.get(i), use);
            rows.add(new MoveScript.Row(i, controls.get(i), seen(body)));
        }
        return new MoveScript(header, rows);
    }

    public static Report replay(MoveScript script, Tolerance tolerance) {
        var body = start(script.header());
        var all = new ArrayList<Diff>();
        double maxPosition = 0, maxVelocity = 0;
        var use = new ItemUse(script.header().setup());
        for (var row : script.rows()) {
            expire(body, script.header().setup(), row.tick());
            step(body, row.held(), use);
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
            if (seen.health() != null) compare(row.tick(), "health", seen.health(), health(body), tolerance.velocity(), all);
            if (seen.fallDistance() != null) compare(row.tick(), "fallDistance", seen.fallDistance(), body.fallDistance(), tolerance.position(), all);
            if (seen.pitch() != null) compare(row.tick(), "pitch", seen.pitch(), body.pitch(), tolerance.position(), all);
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
        body.pitch(s.pitch());
        var setup = header.setup();
        if (setup != null) apply(body, setup);
        var gear = header.gear();
        if (gear != null) {
            body.powderSnow().leatherBoots(gear.leatherBoots());
            body.powderSnow().ticksFrozen(gear.ticksFrozen());
        }
        return body;
    }

    /** A scene's worn items, effects and food, the way the live recorder put them on the body. */
    private static void apply(PlayerPhysics body, MoveScript.Setup setup) {
        body.gliding().equipElytra(setup.elytra());
        body.soulSpeed(setup.soulSpeed());
        body.swiftSneak(setup.swiftSneak());
        body.food(setup.food() == 0 ? 20 : setup.food());
        body.crawling(setup.crawling());
        body.fallDistance(setup.fallDistance());
        applyEffects(body, setup, effects(setup, 0));
    }

    /** The effects still on the body in tick {@code tick}: the game counts one down before the body travels. */
    private static Map<String, Integer> effects(MoveScript.Setup setup, int tick) {
        if (setup.effects() == null) return Map.of();
        var left = setup.effectTicks() == null ? Map.<String, Integer>of() : setup.effectTicks();
        var on = new HashMap<String, Integer>(setup.effects());
        on.keySet().removeIf(name -> left.containsKey(name) && left.get(name) <= tick + 1);
        return on;
    }

    /** Takes the effects that have run out by tick {@code tick} off the body. */
    private static void expire(PlayerPhysics body, MoveScript.Setup setup, int tick) {
        if (setup == null || setup.effectTicks() == null) return;
        var on = effects(setup, tick);
        if (!on.equals(effects(setup, tick - 1))) applyEffects(body, setup, on);
    }

    private static void applyEffects(PlayerPhysics body, MoveScript.Setup setup, Map<String, Integer> effects) {
        body.potions().clear();
        body.potions().depthStrider(setup.depthStrider());
        var fall = FallDamage.Body.HEALTHY;
        if (setup.featherFalling() > 0) fall = fall.withArmor(List.of(Map.of("minecraft:feather_falling", setup.featherFalling())));
        for (var effect : effects.entrySet()) {
            String name = effect.getKey();
            int amplifier = effect.getValue();
            switch (name) {
                case "speed" -> body.potions().speed(amplifier);
                case "slowness" -> body.potions().slowness(amplifier);
                case "jump_boost" -> body.potions().jumpBoost(amplifier);
                case "levitation" -> body.potions().levitation(amplifier);
                case "slow_falling" -> body.potions().slowFalling(true);
                case "dolphins_grace" -> body.potions().dolphinsGrace(true);
                case "blindness" -> body.potions().blindness(true);
                case "resistance" -> { }  // only falls read it, below
                default -> throw new IllegalArgumentException("unknown effect in a script header: " + name);
            }
        }
        // the effect raises the safe fall distance attribute by one block a level
        if (effects.containsKey("jump_boost")) fall = fall.withSafeFall(fall.safeFall() + effects.get("jump_boost") + 1);
        if (effects.containsKey("slow_falling")) fall = fall.withSlowFalling(true);
        if (effects.containsKey("resistance")) fall = fall.withResistance(effects.get("resistance") + 1);
        body.fallBody(fall);
    }

    private static double health(PlayerPhysics body) {
        // the game keeps health in a float
        return Math.max(0, 20f - (float) body.hurt());
    }

    /**
     * One tick's item action ({@code name[:a,b,c]}): {@code wind_charge} and {@code ender_pearl} (thrown along the look), {@code wind_burst:x,y,z},{@code rocket:lifetime}, {@code riptide:level},
     * {@code knockback:strength,dx,dz[,resistance]} or {@code explosion:x,y,z,radius,multiplier[,resistance]}.
     */
    private static void act(PlayerPhysics body, String act) {
        int colon = act.indexOf(':');
        String name = colon < 0 ? act : act.substring(0, colon);
        String[] a = colon < 0 ? new String[0] : act.substring(colon + 1).split(",");
        switch (name) {
            case "wind_burst" -> body.impulses().windBurst(num(a, 0), num(a, 1), num(a, 2));
            case "wind_charge" -> body.throwWindCharge();
            case "ender_pearl" -> body.throwEnderPearl();
            case "rocket" ->body.gliding().rocket((int) num(a, 0));
            case "riptide" -> body.gliding().riptide((int) num(a, 0));
            case "knockback" -> body.impulses().knockback(num(a, 0), num(a, 1), num(a, 2), a.length > 3 ? num(a, 3) : 0);
            case "explosion" -> body.impulses().explosion(num(a, 0), num(a, 1), num(a, 2), num(a, 3), num(a, 4), a.length > 5 ? num(a, 5) : 0);
            default -> throw new IllegalArgumentException("unknown item action in a script: " + act);
        }
    }

    private static double num(String[] a, int i) {
        if (i >= a.length) throw new IllegalArgumentException("an item action is missing argument " + i);
        return Double.parseDouble(a[i].trim());
    }

    /** The ticks the scene's item has been in use; it ends for good on the tick it reaches the item's use time. */
    private static final class ItemUse {
        private final int lasts;
        private int ticks;

        ItemUse(MoveScript.Setup setup) {
            lasts = setup == null ? 0 : setup.useTicks();
        }

        boolean tick(boolean key) {
            return key && (lasts == 0 || ++ticks < lasts);
        }
    }

    private static void step(PlayerPhysics body, MoveScript.Held held, ItemUse use) {
        body.using(use.tick(held.use()));
        // the look turns before the item action, as the live recorder applies them
        body.yaw(body.yaw() + held.turn());
        body.pitch(Math.clamp(body.pitch() + held.tilt(), -90, 90));
        if (held.act() != null) act(body, held.act());
        body.tick(new Controls(held.forward(), 0, held.jump(), held.sprint(), held.sneak(), held.strafe(), 0));
    }

    private static MoveScript.Seen seen(PlayerPhysics b) {
        return new MoveScript.Seen(b.x(), b.y(), b.z(), b.vx(), b.vy(), b.vz(), b.onGround(), b.pose(), b.sprinting(),
                b.powderSnow().ticksFrozen(), health(b), b.fallDistance(), b.pitch());
    }
}
