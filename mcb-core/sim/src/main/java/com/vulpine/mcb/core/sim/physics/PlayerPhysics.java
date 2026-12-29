package com.vulpine.mcb.core.sim.physics;

import com.vulpine.mcb.body.FallDamage;
import com.vulpine.mcb.core.body.InputStage;
import com.vulpine.mcb.core.item.ItemIds;

import java.util.ArrayList;
import java.util.List;

/**
 * A player's motion for one tick of held controls: vanilla's {@code LivingEntity.travel} for a survival
 * player on foot (ground, air, ladders and scaffolding, water), with the body pushing others away. It only
 * moves; what a fall, a sprint or a jump costs is collected by {@link #takeDamage}, {@link #takeSprinted}
 * and {@link #takeJumped} for whoever keeps the body's health and hunger.
 */
public final class PlayerPhysics extends Mover {
    public static final double WIDTH = .6f, HEIGHT = 1.8f, EYE = 1.62f, STEP = .6;
    /** The crouching pose's box and eye, and the crawling (swimming-pose) box and eye, out of water (EntityDimensions of 26.3's Pose table). */
    public static final double CROUCH_HEIGHT = 1.5, CROUCH_EYE = 1.27f, CRAWL_HEIGHT = .6f, CRAWL_EYE = .4f;
    // vanilla keeps speeds, frictions and pushes in floats: the recordings match only with the same rounding
    private static final double WALK = .1f, SPRINT_BOOST = 1 + (double) .3f, SPRINT_JUMP = .2, GRAVITY = .08, AIR_DRAG = .98f;
    private static final float JUMP = .42f, GROUND_FRICTION = .6f, FRICTION = .91f;
    private static final float AIR_WALK = .02f, AIR_SPRINT = .025999999f;
    private static final double CLIMB = .2, CLIMB_LIMIT = .15f;
    private static final double SWIM = .02f, WATER_DRAG = .8f, WATER_SPRINT_DRAG = .9f, WATER_SINK = GRAVITY / 16, SWIM_UP = .04f, SNEAK_SINK = .04;
    private static final double LAVA_SWIM = .02f, LAVA_DRAG = .5, LAVA_SHALLOW_Y_DRAG = .8f, BANK_HOP = .3f;
    /** The share of a fall kept by a tick in lava ({@code FlowingFluid.getFallDistanceMultiplier}). */
    private static final float LAVA_FALL = .5f;
    @Override
    double restingFall() { return -GRAVITY * AIR_DRAG; }

    /** Speeds below this read as standing still. */
    private static final double STILL = .003;
    private static final int JUMP_DELAY = 10;
    private static final double SHALLOW = .4;
    private static final double NOWHERE = Double.POSITIVE_INFINITY;

    private double yaw, pitch;
    private double waterDepth;
    private double lavaDepth;
    private boolean sneaking, sprinting, jumped;
    private int jumpDelay;
    private boolean wasGrounded;
    private boolean inWeb, inBush;
    /** Whether the eyes were under water when the tick began: the keys, read before it, still see the last tick's. */
    private boolean eyeUnder;
    /** Cobweb's stuck multiplier (0.25, 0.05, 0.25): the next move is scaled and the velocity then zeroed. */
    private static final double[] COBWEB = {.25, .05f, .25};
    /** How much the game shrinks the body's box to see what it is inside of, and the squared length under which a way counts as none. */
    private static final double INSIDE = 1e-5, SHORTEST_LEG = 1e-7;
    private static final double[] BERRY_BUSH = {.800000011920929, .75, .800000011920929};
    private double damage, sprinted, swum, fallTaken, hurtTotal;
    /** The height the burst it rides hit it at, {@link #NOWHERE} when it rides none: a fall counts in full. */
    private double launchedFrom = NOWHERE;
    private FallDamage.Body fallBody = FallDamage.Body.HEALTHY;
    /** What the input stage reads of the body besides its keys. */
    private int swiftSneak, food = 20;
    private boolean using, keysUsing, crawling, crouchedByFit, crawledByFit;
    private double eye = EYE;
    /** The four motion slices, each its own class; no-ops until filled in. */
    private final BlockEffects blocks = new BlockEffects(this);
    private final PotionEffects potions = new PotionEffects(this);
    private final Impulses impulses = new Impulses(this);
    private final WindCharges windCharges = new WindCharges(this);
    private final EnderPearls enderPearls = new EnderPearls(this);
    /** Where the last tick took the feet, from where it found them (x, y, z). */
    private final double[] moved = new double[3];
    private final Gliding gliding = new Gliding(this);
    private final PowderSnow powder = new PowderSnow(this);

    public PlayerPhysics(PhysicsWorld world, double x, double y, double z) {
        super(world, x, y, z, WIDTH, HEIGHT, STEP);
        waterDepth = world.waterOver(box());
        lavaDepth = world.lavaOver(box());
    }

    /** The status effects and enchantments that change motion; set them here. */
    public PotionEffects potions() { return potions; }

    public double yaw() { return yaw; }

    public void yaw(double degrees) { yaw = degrees; }

    /** Pitch in degrees, positive looking down (what flight and a Riptide throw follow). */
    public double pitch() { return pitch; }

    public void pitch(double degrees) { pitch = degrees; }

    /** Powder snow: stuck, leather boots on top, and the freezing. */
    public PowderSnow powderSnow() { return powder; }

    @Override
    protected boolean walksOnPowderSnow() { return powder != null && powder.walksOn(); }

    @Override
    protected double[] stuck() {
        double[] snow = powder == null ? null : powder.stuck();
        return snow != null ? snow : inWeb ? COBWEB : inBush ? BERRY_BUSH : null;
    }

    /** Elytra, rockets and Riptide. */
    public Gliding gliding() { return gliding; }

    /** Health lost to something other than a landing (a wall met in flight). */
    void take(double hurt) {
        damage += hurt;
        hurtTotal += hurt;
    }

    public boolean inWater() { return waterDepth > 0; }

    public boolean inLava() { return lavaDepth > 0; }

    public boolean eyeInWater() { return world().underWater(x(), y() + eye, z()); }

    /** Height of the eyes above the feet in the current pose. */
    public double eye() { return eye; }

    public boolean sneaking() { return sneaking; }

    public boolean sprinting() { return sprinting; }

    /** A swimmer: a sprint begun with the eyes under water, kept while it wades. */
    public boolean swimming() { return swimming; }

    /** The game's pose name for what the body does now (what a recording of the live body reads). */
    public String pose() { return gliding.pose() != null ? gliding.pose() : swimming || crawling || crawledByFit ? "SWIMMING" : sneaking || crouchedByFit ? "CROUCHING" : "STANDING"; }

    /** Sets the motion the body carries into its next tick (the start of a replayed move). */
    public void velocity(double x, double y, double z) {
        vx = x;
        vy = y;
        vz = z;
    }
    private boolean swimming;

    /** The block the body hangs on, by name, or null. */
    public String climbing() { return world().climbable(x(), y(), z()); }

    /** What decides a fall's cost right now (the body's health and effects). */
    public void fallBody(FallDamage.Body body) { fallBody = body; }

    /** Swift Sneak level on the leggings (0 to 3). */
    public void swiftSneak(int level) { swiftSneak = level; }

    /** Soul Speed level on the boots (0 to 3). */
    public void soulSpeed(int level) { blocks.soulSpeed(level); }

    @Override protected double bounced(double wanted, double moved, String block) { return blocks.bounce(wanted, moved, block); }

    /** Food level (sprinting needs more than {@value InputStage#SPRINT_FOOD}). */
    public void food(int level) { food = level; }

    /** Whether an item is in use (eating, drawing a bow, blocking): the keys are scaled to a fifth. */
    public void using(boolean held) { using = held; }

    /** Whether the body crawls (swimming pose out of water): its keys are slowed like a sneak. */
    public void crawling(boolean on) {
        crawling = on;
        updatePose();
    }

    /** Health lost to landings since the last call. */
    public double takeDamage() {
        double d = damage;
        damage = 0;
        return d;
    }

    /** Blocks sprinted on foot since the last call. */
    public double takeSprinted() {
        double d = sprinted;
        sprinted = 0;
        return d;
    }

    /** Blocks swum since the last call. */
    public double takeSwum() {
        double d = swum;
        swum = 0;
        return d;
    }

    /** Whether the body jumped off the ground since the last call. */
    public boolean takeJumped() {
        boolean j = jumped;
        jumped = false;
        return j;
    }

    @Override protected boolean descending() { return sneaking; }

    @Override
    protected void landed(double blocks, String block) {
        double counted = Math.min(blocks, Math.max(0, launchedFrom - y()));
        double hurt = FallDamage.damage(counted, block, fallBody);
        damage += hurt;
        hurtTotal += hurt;
        fallTaken += hurt;
    }

    /** The pushes from outside (hits, explosions, wind bursts); they apply at the start of the next tick. */
    Impulses impulses() { return impulses; }

    /** Throws a wind charge along the look; it flies from the next tick on and pushes when it bursts in reach. */
    public void throwWindCharge() { windCharges.throwOne(); }

    WindCharges windCharges() { return windCharges; }

    /** Throws an ender pearl along the look; false while the use cooldown runs. A landing pearl carries the body there for 5 health. */
    public boolean throwEnderPearl() { return enderPearls.throwOne(); }

    EnderPearls enderPearls() { return enderPearls; }

    double[] moved() { return moved.clone(); }

    /** A wind burst's push: the landing after it costs only what lies below this height. */
    void forgiveFallFromHere() { launchedFrom = y(); }

    /** A mace smash keeps the lower of this height and one already forgiven. */
    void forgiveFallDownTo(double height) { launchedFrom = Math.min(launchedFrom, height); }

    int food() { return food; }

    @Override
    protected void resetFall() {
        super.resetFall();
        launchedFrom = NOWHERE;
    }

    /**
     * A shove upward that carries the body {@code rise} blocks higher than where it is, under this tick-by-tick gravity and
     * drag (a wind charge popped at the feet). Nothing holds it up any more. The landing after it costs only what lies below
     * where it was launched (LivingEntity.causeFallDamage).
     */
    public void launch(double rise) {
        double low = 0, high = 4;
        for (int i = 0; i < 40; i++) {
            double mid = (low + high) / 2;
            if (riseOf(mid) < rise) low = mid;
            else high = mid;
        }
        vy = high;
        launchedFrom = y();
        leaveGround();
    }

    /** How far a body thrown upward at {@code speed} climbs before it turns. */
    static double riseOf(double speed) {
        double height = 0;
        for (double v = speed; v > 0; v = (v - GRAVITY) * AIR_DRAG) height += v;
        return height;
    }

    /** Every point of health lost over the body's whole life (landings and walls); not reset by {@link #takeDamage}. */
    public double hurt() { return hurtTotal; }

    /** Health lost to landings over the body's whole life (not reset by {@link #takeDamage}). */
    public double fallTaken() { return fallTaken; }

    /** One tick of motion under these controls. */
    public void tick(Controls controls) {
        double fromX = x(), fromY = y(), fromZ = z();
        // a body placed inside powder snow is stuck on its very first move (no earlier tick has set it)
        powder.begin(world().powderSnowAround(x(), y(), z(), WIDTH / 2, HEIGHT, fallDistance()));
        impulses.apply();
        if (jumpDelay > 0) jumpDelay--;
        // live recordings (head-bump, honey-jump) rejump the tick after landing, however few ticks the hop took: landing ends the delay
        if (onGround() && !wasGrounded) jumpDelay = 0;
        wasGrounded = onGround();
        yaw += controls.turn();
        pitch = Math.clamp(pitch + controls.tilt(), -90, 90);
        sneaking = controls.sneak();
        boolean waterLastTick = inWater();
        waterDepth = world().waterOver(box());
        lavaDepth = world().lavaOver(box());
        potions.beforeTravel();
        boolean eyeUnderAtKeys = eyeUnder;
        eyeUnder = eyeInWater();
        // the client's input stage: use, sneak and crawl slow the keys, and a sprint ends on a wall, hunger or wading.
        // The keys are read before the tick looks at the water, so they see what the last tick saw.
        var keys = InputStage.apply(new InputStage.State(controls.forward(), controls.strafe(), sneaking || crouchedByFit, controls.sprint(), crawling || crawledByFit, keysUsing,
                false, InputStage.sneakSpeed(swiftSneak), food, potions.blind(), false, waterLastTick, eyeUnderAtKeys, sprinting, horizontalCollision(), swimming));
        keysUsing = using; // the keys are read before the tick's item use: it slows them from the next tick
        sprinting = keys.sprint();
        // Entity.updateSwimming: a swim begins with the eyes and the feet's block both in water
        swimming = sprinting && inWater() && (swimming || eyeUnder && world().waterAt((int) Math.floor(x()), (int) Math.floor(y()), (int) Math.floor(z())));
        // Entity.baseTick pushes a body in flowing fluid before the input stage, so the push is judged on last tick's speed
        if (!gliding.active()) blocks.current();
        settleSpeed();
        double forward = keys.forward();
        double strafe = keys.strafe();
        gliding.watch(controls);
        jump(controls.jump());
        if (gliding.active()) {
            gliding.tick(controls);
        } else if (inWater()) {
            swim(forward, strafe, controls.jump());
        } else if (inLava()) {
            wade(forward, strafe, controls.jump());
        } else {
            walk(forward, strafe, controls.jump());
        }
        gliding.unwind();
        powder.end(world().powderSnowAround(x(), y(), z(), WIDTH / 2, HEIGHT, fallDistance()));
        // WebBlock.entityInside: a body in a cobweb is stuck for its next move and the fall is forgiven
        inWeb = world().count("minecraft:cobweb", x(), y(), z(), WIDTH / 2, HEIGHT) > 0;
        // SweetBerryBushBlock.entityInside: the same, held less
        inBush = world().count("minecraft:sweet_berry_bush", x(), y(), z(), WIDTH / 2, HEIGHT) > 0;
        if (inWeb || inBush || passedClimbable(fromX, fromY, fromZ)) forgiveFall();
        countFall(inWater() || world().waterOver(box()) > 0 ? 0 : inLava() ? LAVA_FALL : 1);
        moved[0] = x() - fromX;
        moved[1] = y() - fromY;
        moved[2] = z() - fromZ;
        double travelled = Math.hypot(x() - fromX, z() - fromZ);
        if (inWater()) swum += travelled;
        else if (sprinting && onGround()) sprinted += travelled;
        updatePose();
        enderPearls.step(); // after the walk, as the game ticks a thrown pearl after its thrower: an arrival is not a step walked
        // the charges tick after the body: a burst is in the motion this tick ends with, and moves it on the next
        windCharges.step();
        impulses.apply();
    }

    /**
     * The pose after a tick ({@code Player.updatePlayerPose}): the one the keys ask for (crouching while sneaking, else standing)
     * when its box fits where the body is; otherwise crouching when that fits, else crawling. A crawl set by a scene stays. Its
     * box and eye follow. A glide, a spin or a swim is the low box.
     */
    private void updatePose() {
        // Player.updatePlayerPose: when not even the crawling box fits (a body set down partly inside a block), the pose is left as it was.
        if (!fits(CRAWL_HEIGHT)) return;
        crouchedByFit = false;
        crawledByFit = false;
        // Pose.FALL_FLYING, SWIMMING and SPIN_ATTACK are all the low box with the low eye
        if (gliding.pose() != null || swimming) {
            resize(CRAWL_HEIGHT);
            eye = CRAWL_EYE;
            return;
        }
        double wanted = sneaking ? CROUCH_HEIGHT : HEIGHT;
        if (crawling) {
            resize(CRAWL_HEIGHT);
            eye = CRAWL_EYE;
            return;
        }
        if (!fits(wanted)) {
            if (fits(CROUCH_HEIGHT)) crouchedByFit = !sneaking;
            else crawledByFit = true;
        }
        double height = crawledByFit ? CRAWL_HEIGHT : sneaking || crouchedByFit ? CROUCH_HEIGHT : HEIGHT;
        resize(height);
        eye = crawledByFit ? CRAWL_EYE : height == CROUCH_HEIGHT ? CROUCH_EYE : EYE;
    }

    private boolean fits(double height) {
        return world().free(Aabb.at(x(), y(), z(), WIDTH, height), stance(false));
    }

    /**
     * {@code Entity.onInsideBlock}: whether something to climb forgives the fall. The game follows the tick's move one axis at a
     * time, height first, and asks each block once, on the first of those legs in which the body's box touches it: the fall is
     * forgiven when the feet's middle goes through the block on that same leg.
     */
    private boolean passedClimbable(double fromX, double fromY, double fromZ) {
        if (fallDistance() == 0) return false;
        double[] at = {fromX, fromY, fromZ}, to = {x(), y(), z()};
        boolean zFirst = Math.abs(to[0] - at[0]) < Math.abs(to[2] - at[2]);
        int[] order = zFirst ? new int[] {1, 2, 0} : new int[] {1, 0, 2};
        List<Aabb> legs = new ArrayList<>(3);
        for (int axis : order) {
            double from = at[axis], way = to[axis] - from;
            if (way == 0) continue;
            int step = way < 0 ? -1 : 1;
            if (way * way >= SHORTEST_LEG) {
                for (int cell = (int) Math.floor(from), end = (int) Math.floor(to[axis]); ; cell += step) {
                    at[axis] = cell;
                    int cx = (int) Math.floor(at[0]), cy = (int) Math.floor(at[1]), cz = (int) Math.floor(at[2]);
                    Aabb block = new Aabb(cx, cy, cz, cx + 1, cy + 1, cz + 1);
                    if (world().forgivesFall(cx, cy, cz) && legs.stream().noneMatch(block::intersects)) return true;
                    if (cell == end) break;
                }
            }
            at[axis] = from;
            legs.add(box().inflate(-INSIDE, -INSIDE).move(at[0] - to[0], at[1] - to[1], at[2] - to[2]).expand(axis == 0 ? way : 0, axis == 1 ? way : 0, axis == 2 ? way : 0));
            at[axis] = to[axis];
        }
        return false;
    }

    private void settleSpeed() {
        if (vx * vx + vz * vz < STILL * STILL) vx = vz = 0;
        if (Math.abs(vy) < STILL) vy = 0;
    }

    private void jump(boolean held) {
        if (!held) {
            jumpDelay = 0;
        } else if (inWater() && (!onGround() || waterDepth > SHALLOW)) {
            vy += SWIM_UP;
        } else if (inLava() && (!onGround() || lavaDepth > SHALLOW)) {
            vy += SWIM_UP;
        } else if (onGround() && jumpDelay == 0) {
            vy = Math.max(potions.jump(JUMP * (float) blocks.jumpFactor()), vy);
            if (sprinting) accelerate(SPRINT_JUMP);
            jumpDelay = JUMP_DELAY;
            jumped = true;
        }
        if (sneaking && inWater()) vy -= SNEAK_SINK;
    }

    /**
     * The walking-speed attribute before the potion multipliers: Soul Speed and the frost add to the base value, then a
     * sprint multiplies it.
     */
    double baseSpeed() {
        return (WALK + blocks.speedBonus() + powder.speedBonus()) * (sprinting ? SPRINT_BOOST : 1);
    }

    private void walk(double forward, double strafe, boolean jumpHeld) {
        boolean grounded = onGround();
        float friction = (grounded ? (float) blocks.friction(GROUND_FRICTION) : 1) * FRICTION;
        float speed = (float) (baseSpeed() * potions.speedFactor());
        accelerate(forward, strafe, grounded ? blocks.groundSpeed(speed, GROUND_FRICTION) : sprinting ? AIR_SPRINT : AIR_WALK);
        if (climbing() != null) holdOn();
        moveByVelocity(sneaking);
        // powder snow is not climbable, but a body in leather boots that started the tick inside it climbs out the same way
        if ((horizontalCollision() || jumpHeld) && (climbing() != null || powder.inPowderSnow() && powder.walksOn())) vy = CLIMB;
        blocks.afterMove();
        vy = potions.gravity(vy, (vy - GRAVITY) * AIR_DRAG);
        vx *= friction;
        vz *= friction;
        blocks.settle();
    }

    /** On a ladder, vine or scaffolding a body moves slowly, slides down slowly and holds on when sneaking (not on scaffolding). */
    private void holdOn() {
        resetFall();
        vx = Math.clamp(vx, -CLIMB_LIMIT, CLIMB_LIMIT);
        vz = Math.clamp(vz, -CLIMB_LIMIT, CLIMB_LIMIT);
        vy = Math.max(vy, -CLIMB_LIMIT);
        if (vy < 0 && sneaking && !ItemIds.SCAFFOLDING.equals(climbing())) vy = 0;
    }

    private void swim(double forward, double strafe, boolean jumping) {
        double before = y();
        if (swimming) {
            // LivingEntity.travelInWater: a swimming body's rise or sink eases toward where it looks
            double look = Gliding.look(yaw, pitch())[1];
            if (look <= 0 || jumping || world().underWater(x(), y() + 1 - .1, z())) vy += (look - vy) * (look < -.2 ? .085 : .06);
        }
        // the footing is read before the move, for the speed and the drag alike
        double drag = potions.waterDrag(sprinting ? WATER_SPRINT_DRAG : WATER_DRAG);
        accelerate(forward, strafe, potions.swimSpeed(SWIM));
        moveByVelocity(false);
        if (horizontalCollision() && climbing() != null) vy = CLIMB;
        boolean falling = vy <= 0;
        vx *= drag;
        vz *= drag;
        vy *= WATER_DRAG;
        if (!sprinting) vy = falling && Math.abs(vy - .005) >= STILL && Math.abs(vy - WATER_SINK) < STILL ? -STILL : vy - WATER_SINK;
        hopOut(before, jumping);
        blocks.settle();
    }

    /** {@code LivingEntity.jumpOutOfFluid}: a body pressed against the bank hops out where there is room above, if it swims or holds jump. */
    private void hopOut(double before, boolean jumping) {
        if ((jumping || swimming) && horizontalCollision() && climbsOut(vy + .6f - y() + before)) vy = BANK_HOP;
    }

    /** {@code LivingEntity.travelInLava}: half the speed is lost each tick (less of the fall where the lava was shallow as the tick began). */
    private void wade(double forward, double strafe, boolean jumping) {
        double before = y();
        boolean falling = vy <= 0;
        accelerate(forward, strafe, LAVA_SWIM);
        moveByVelocity(false);
        double gravity = potions.fluidGravity(falling);
        if (lavaDepth <= SHALLOW) {
            vx *= LAVA_DRAG;
            vy *= LAVA_SHALLOW_Y_DRAG;
            vz *= LAVA_DRAG;
            if (!sprinting) vy = falling && Math.abs(vy - .005) >= STILL && Math.abs(vy - gravity / 16) < STILL ? -STILL : vy - gravity / 16;
        } else {
            vx *= LAVA_DRAG;
            vy *= LAVA_DRAG;
            vz *= LAVA_DRAG;
        }
        vy -= gravity / 4;
        hopOut(before, jumping);
        blocks.settle();
    }

    private boolean climbsOut(double up) {
        Aabb lifted = box().move(vx, up, vz);
        return world().free(lifted, stance(false)) && !world().containsLiquid(lifted);
    }

    /**
     * {@code Entity.moveRelative}: the keys' vector (sideways, forward), cut to length 1 when longer, scaled by
     * {@code speed} and turned by the yaw.
     */
    private void accelerate(double forward, double strafe, double speed) {
        double length = strafe * strafe + forward * forward;
        if (length < 1e-7) return;
        double scale = length > 1 ? speed / Math.sqrt(length) : speed;
        double sideways = strafe * scale, ahead = forward * scale;
        float radians = (float) yaw * Gliding.RADIANS;
        double sin = Gliding.sin(radians), cos = Gliding.cos(radians);
        vx += sideways * cos - ahead * sin;
        vz += ahead * cos + sideways * sin;
    }

    /** Adds speed along the look direction. */
    private void accelerate(double by) {
        float radians = (float) yaw * Gliding.RADIANS;
        vx -= Gliding.sin(radians) * by;
        vz += Gliding.cos(radians) * by;
    }

    /** {@code Entity.push}: two bodies that overlap shove each other apart (a climbing body does not budge). */
    public void pushApart(PlayerPhysics other) {
        if (!box().intersects(other.box())) return;
        double[] push = shove(other.x() - x(), other.z() - z());
        if (push == null || climbing() != null || other.climbing() != null) return;
        vx -= push[0];
        vz -= push[1];
        other.vx += push[0];
        other.vz += push[1];
    }

    /** Something that does not budge (a person) shoves this body away. */
    public void pushedBy(Aabb other) {
        if (!box().intersects(other) || climbing() != null) return;
        double[] push = shove(x() - (other.minX() + other.maxX()) / 2, z() - (other.minZ() + other.maxZ()) / 2);
        if (push == null) return;
        vx += push[0];
        vz += push[1];
    }

    private static double[] shove(double dx, double dz) {
        double far = Math.max(Math.abs(dx), Math.abs(dz));
        if (far < .01) return null;
        double root = Math.sqrt(far);
        double strength = Math.min(1, 1 / root) * .05;
        return new double[] {dx / root * strength, dz / root * strength};
    }
}
