package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.nav.MotorStatus;
import com.vulpine.mcb.core.nav.MovePolicy;
import com.vulpine.mcb.core.nav.NavTerrain;
import com.vulpine.mcb.core.nav.RouteOrder;
import com.vulpine.mcb.core.nav.Spot;
import com.vulpine.mcb.core.nav.StepOrder;
import com.vulpine.mcb.core.nav.StepRules;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ShapeTable;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PhysicsWorld;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.MemoryWorld;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** One player on motors in a small world, with the least a body needs to have hands. */
final class MotorRig implements MotorBody, NavTerrain {
    static final MovePolicy MOVES = new MovePolicy(true, true, true, 3, 3, true, true);
    static final Set<String> PROTECTED = Set.of("minecraft:gold_block");
    static final StepRules RULES = new StepRules(true, true, true, true, 8, 40, Map.of(), 3, 160, List.of("minecraft:cobblestone"),
        PROTECTED, Set.of(new Cell(50, 64, 50)));

    final MemoryWorld world = new MemoryWorld();
    final Map<String, Integer> items = new TreeMap<>();
    final PlayerPhysics player;
    final SimMotors motors;
    Set<Cell> keepShut = Set.of();
    private final Digger digger;
    private double pitch;
    int food = 20;
    FallDamage.Body fall = FallDamage.Body.HEALTHY;
    /** What the motors held last tick. */
    Controls held = Controls.STOP;

    MotorRig() {
        player = new PlayerPhysics(new PhysicsWorld(world, shapes(), blocks()), .5, 64, .5);
        player.yaw(-90); // along +x
        trident = new HeldUse.Trident(player);
        digger = new Digger(player, world, blocks());
        motors = new SimMotors(this, this, () -> com.vulpine.mcb.core.body.WalkRules.OPEN.withKeepShut(keepShut));
    }

    MotorRig floor(int x0, int x1) {
        world.fill(new Box(new Cell(x0, 60, -4), new Cell(x1, 63, 4)), "minecraft:stone");
        return this;
    }

    MotorRig block(int x, int y, int z, String state) {
        world.set(new Cell(x, y, z), state);
        return this;
    }

    MotorRig give(String item, int n) {
        items.merge(item, n, Integer::sum);
        return this;
    }

    MotorRig settle() {
        for (int i = 0; i < 2; i++) player.tick(Controls.STOP);
        return this;
    }

    /** Runs until the order ends, at most this many ticks. */
    MotorStatus run(int most) {
        ticks = 0;
        for (; ticks < most && motors.active(); ticks++) tick();
        return motors.status();
    }

    void tick() {
        trident.tick();
        held = motors.tick(false);
        pitch = Math.clamp(pitch + motors.tilt(), -90, 90);
        player.pitch(pitch);
        player.fallBody(fall);
        player.tick(held);
    }

    static RouteOrder route(Spot... points) {
        return new RouteOrder("r", List.of(points), MOVES, false, .2, Set.of());
    }

    static StepOrder step(String kind, Spot source, Spot target, List<Cell> breaks, List<Cell> places) {
        return step(kind, source, target, breaks, places, List.of(), kind.equals("pillar") ? target : null, RULES);
    }

    static StepOrder step(String kind, Spot source, Spot target, List<Cell> breaks, List<Cell> places, List<Cell> scaffold,
                          Spot exit, StepRules rules) {
        return new StepOrder("s", source, target, kind, breaks, places, scaffold, exit, rules, Map.of());
    }

    String state(int x, int y, int z) {
        return world.state(new Cell(x, y, z));
    }

    @Override public PlayerPhysics physics() { return player; }

    @Override public double pitch() { return pitch; }

    @Override
    public Condition condition() {
        return new Condition(player.vx(), player.vz(), player.inWater(), player.eyeInWater(), 300, 300,
            new Vitals(20, 20, food, 5), fall);
    }

    @Override public Inventory inventory() { return new Inventory(new HashMap<>(items), 20); }

    @Override
    public boolean dig(Cell cell, String tool) {
        if (!digger.dig(cell, tool)) return false;
        world.set(cell, "minecraft:air");
        return true;
    }

    @Override
    public boolean put(Cell cell, String item) {
        if (items.getOrDefault(item, 0) == 0) return false;
        items.merge(item, -1, Integer::sum);
        world.set(cell, item.equals("minecraft:scaffolding") ? "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]" : item);
        return true;
    }

    /** Entities hit, in order. */
    final java.util.List<String> strikes = new java.util.ArrayList<>();

    @Override
    public String strike(String id) {
        strikes.add(id);
        return "";
    }

    int uses, ticks;

    @Override public boolean carries(String item) { return items.getOrDefault(item, 0) > 0; }

    @Override public boolean cooling(String item) { return false; }

    @Override public void hold(String item) { }

    @Override
    public boolean use(String item) {
        if (!carries(item)) return false;
        if (item.equals(com.vulpine.mcb.core.item.ItemIds.WIND_CHARGE)) {
            HeldUse.charge(player, pitch);
            items.merge(item, -1, Integer::sum);
        } else {
            Cell at = HeldUse.under(world, player, pitch, item);
            if (at == null) return false;
            boolean scoop = item.equals(com.vulpine.mcb.core.item.ItemIds.BUCKET);
            world.set(at, scoop ? "minecraft:air" : "minecraft:water[level=0]");
            items.merge(item, -1, Integer::sum);
            items.merge(scoop ? com.vulpine.mcb.core.item.ItemIds.WATER_BUCKET : com.vulpine.mcb.core.item.ItemIds.BUCKET, 1, Integer::sum);
        }
        uses++;
        return true;
    }

    int riptide;
    boolean crowded;
    private final HeldUse.Trident trident;

    @Override public boolean draw() { return trident.draw(riptide); }
    @Override public int drawn() { return trident.drawn(); }
    @Override public boolean loose() { return trident.loose(riptide); }
    @Override public void lower() { trident.lower(); }
    @Override public boolean clear(double yaw, double reach) { return !crowded; }

    @Override
    public boolean wear() {
        player.gliding().equipElytra(carries("minecraft:elytra"));
        return player.gliding().elytra();
    }

    @Override public void shed() { player.gliding().equipElytra(false); }

    @Override public int rockets() { return items.getOrDefault("minecraft:firework_rocket", 0); }

    @Override
    public boolean light() {
        if (rockets() == 0 || !player.gliding().rocket(27)) return false;
        items.merge("minecraft:firework_rocket", -1, Integer::sum);
        return true;
    }

    private final Columns columns = new Columns(this);

    @Override public int top(int x, int z) { return columns.top(x, z); }

    @Override
    public void toggle(Cell door) {
        String state = world.state(door);
        String powered = BlockState.property(state, "powered");
        if (BlockState.property(state, "open") == null) {
            world.set(door, BlockState.parse(state).with("powered", String.valueOf(powered.equals("false"))).toString());
            return;
        }
        boolean open = "true".equals(BlockState.property(state, "open"));
        world.set(door, BlockState.parse(state).with("open", String.valueOf(!open)).toString());
    }

    @Override public WorldView world() { return world; }

    @Override public BlockShapes shapes() { return ShapeTable.vanilla(); }

    @Override public BlockTable blocks() { return BlockTable.vanilla(); }
}
