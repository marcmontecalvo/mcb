package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.body.FlightPlanner;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.nav.Condition;
import com.vulpine.mcb.core.nav.Frost;
import com.vulpine.mcb.core.nav.Defense;
import com.vulpine.mcb.core.nav.Meals;
import com.vulpine.mcb.core.nav.NavPorts;
import com.vulpine.mcb.core.nav.Navigator;
import com.vulpine.mcb.core.nav.PlanBudget;
import com.vulpine.mcb.core.nav.BodySense;
import com.vulpine.mcb.core.item.ItemIds;
import com.vulpine.mcb.core.sim.motor.Digger;
import com.vulpine.mcb.core.sim.motor.HeldUse;
import com.vulpine.mcb.core.sim.motor.MotorBody;
import com.vulpine.mcb.core.sim.motor.SimMotors;
import com.vulpine.mcb.core.sim.physics.Aabb;
import com.vulpine.mcb.core.sim.physics.Controls;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import java.util.List;

/** Binds the real navigator to one simulated player's senses, hands and motor controls. */
final class BodyTravel implements MotorBody, BodySense, Meals, Defense {
    private final SimBody body;
    private final PlayerPhysics physics;
    private final BodyHealth health;
    private final Digger digger;
    private final Navigator navigator;
    private final SimMotors motors;
    private double pitch;
    /** How long each rocket burns. */
    private final java.util.random.RandomGenerator fuses;

    BodyTravel(SimBody body, Cell feet, BodyHealth health) {
        this.body = body;
        this.health = health;
        Simulation sim = body.sim();
        physics = new PlayerPhysics(sim.physics(), feet.x() + .5, feet.y(), feet.z() + .5);
        fuses = new java.util.Random(body.id().hashCode());
        trident = new HeldUse.Trident(physics);
        digger = new Digger(physics, sim.world(), sim.terrain().blocks());
        motors = new SimMotors(this, sim.terrain(), () -> navigator().rules());
        navigator = new Navigator(body.id(), new NavPorts(motors, this, sim.terrain(),
            (x, y, z, radius) -> sim.entitiesNear(body.id(), x, y, z, radius),
            PlanBudget.LIVE_NODES, sim.hub().claims(), sim.navEvents(body.id()), this, this));
    }

    Navigator navigator() { return navigator; }

    boolean aloft() { return motors.aloft(); }

    @Override public PlayerPhysics physics() { return physics; }

    @Override
    public java.util.List<double[]> others() {
        Pose p = pose();
        return body.sim().entitiesNear(body.id(), p.x(), p.y(), p.z(), 4).stream().filter(e -> e.player() || e.bodyId() != null)
            .map(e -> new double[] {e.x(), e.y(), e.z()}).toList();
    }

    @Override public double pitch() { return pitch; }
    @Override public Condition condition() { return health.condition(physics).withFrost(frost()); }

    /** Leather worn (read from the armour on the body, so a plan made before the first tick knows it) and the freeze ticks. */
    private Frost frost() {
        var worn = body.worn();
        boolean boots = isLeather(worn.get("boots"));
        boolean any = boots || isLeather(worn.get("helmet")) || isLeather(worn.get("chestplate")) || isLeather(worn.get("leggings"));
        return new Frost(physics.powderSnow().ticksFrozen(), boots, any, physics.powderSnow().inPowderSnow());
    }

    /** Reads the worn armour into the physics: leather boots stand on powder snow, any leather piece stops the freezing. */
    private void dress() {
        Frost f = frost();
        physics.powderSnow().leatherBoots(f.leatherBoots());
        physics.powderSnow().freezeImmune(f.leatherArmour());
    }

    private static boolean isLeather(String item) { return item != null && item.startsWith("minecraft:leather_"); }
    @Override public Inventory inventory() { return body.inventory(); }
    @Override public boolean hasFood() { return body.food(null) != null; }
    @Override public Action eat() { return body.startMeal(null); }

    /** The sim spawns no hostile, so no walk here ever has one to fight. */
    @Override public Action fight(FightOrder order) { return ActionHandle.failed(SimReasons.NOT_SIMULATED, "hostile mobs"); }

    @Override public void stop(String reason) { }

    @Override
    public Pose pose() {
        return new Pose(physics.x(), physics.y(), physics.z(), (float) physics.yaw(), (float) pitch, physics.onGround());
    }

    void move(boolean handsBusy) {
        trident.tick();
        var controls = motors.tick(handsBusy);
        pitch = Math.clamp(pitch + motors.tilt(), -90, 90);
        dress();
        physics.pitch(pitch);
        physics.fallBody(condition().fall());
        physics.tick(controls);
        health.tick(physics);
    }

    /** A tick of motion under these controls: no walk, the hands at work. */
    void drive(Controls controls) {
        dress();
        physics.fallBody(condition().fall());
        physics.tick(controls);
        health.tick(physics);
    }

    @Override
    public boolean dig(Cell cell, String tool) {
        if (!digger.dig(cell, tool)) return false;
        body.removeBlock(cell, tool);
        return true;
    }

    @Override
    public boolean put(Cell cell, String item) {
        return BodyOps.motorPlace(body, cell, item);
    }

    private long chargeReady;
    private final HeldUse.Trident trident;

    @Override public boolean carries(String item) { return body.items().count(item) > 0; }
    @Override public boolean cooling(String item) { return item.equals(ItemIds.WIND_CHARGE) && body.sim().tick() < chargeReady; }
    @Override public void hold(String item) { }

    @Override
    public boolean use(String item) {
        if (!carries(item) || cooling(item)) return false;
        if (item.equals(ItemIds.WIND_CHARGE)) {
            HeldUse.charge(physics, pitch);
            body.items().remove(item, 1);
            chargeReady = body.sim().tick() + HeldUse.CHARGE_COOLDOWN;
            return true;
        }
        Cell at = HeldUse.under(body.sim().world(), physics, pitch, item);
        return at != null && BodyOps.bucket(body, at, item);
    }

    @Override public boolean draw() { return trident.draw(riptide()); }
    @Override public int drawn() { return trident.drawn(); }
    @Override public boolean loose() { return trident.loose(riptide()); }
    @Override public void lower() { trident.lower(); }
    @Override public boolean clear(double yaw, double reach) { return true; }

    private int riptide() {
        return inventory().stacks().stream().mapToInt(s -> s.level(ItemIds.RIPTIDE)).max().orElse(0);
    }

    /** The wings stay in the bag here; the physics is told that they are on. */
    @Override
    public boolean wear() {
        physics.gliding().equipElytra(carries(ItemIds.ELYTRA));
        return physics.gliding().elytra();
    }

    @Override public void shed() { physics.gliding().equipElytra(false); }
    @Override public int rockets() { return body.items().count(ItemIds.ROCKET); }

    @Override
    public boolean light() {
        if (!carries(ItemIds.ROCKET) || !physics.gliding().rocket(HeldUse.fuse(fuses))) return false;
        body.items().remove(ItemIds.ROCKET, 1);
        return true;
    }

    @Override
    public FlightPlanner.Wings wings() {
        int uses = carries(ItemIds.ELYTRA) ? inventory().uses().getOrDefault(ItemIds.ELYTRA, List.of()).stream().mapToInt(n -> n).max().orElse(HeldUse.ELYTRA_USES) : 0;
        return new FlightPlanner.Wings(uses, rockets());
    }

    @Override
    public void toggle(Cell door) {
        BodyOps.toggle(body.sim().world(), door);
    }

    @Override
    public String strike(String id) {
        return SimFight.shove(body, id);
    }

    void pushApart(BodyTravel other) { physics.pushApart(other.physics); }

    void pushedBy(Cell feet) {
        physics.pushedBy(Aabb.at(feet.x() + .5, feet.y(), feet.z() + .5, PlayerPhysics.WIDTH, PlayerPhysics.HEIGHT));
    }
}
