package com.vulpine.mcb.body;

import com.vulpine.mcb.core.combat.BossPlan;
import com.vulpine.mcb.core.combat.Kite;
import com.vulpine.mcb.core.combat.Pack;
import com.vulpine.mcb.core.combat.Profiles;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FightOrder.Lift;
import com.vulpine.mcb.core.body.Hostiles;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Entity ops of the body: attack (per tick), use, eat (per tick). Player-legal calls only. */
final class BodyEntity {
    private BodyEntity() {}

    /** A per-tick task: step returns null while running, "done", or a failure reason. */
    interface Task {
        String name();
        long requestSequence();
        String step(ServerPlayer player);
        Map<String, Object> result(ServerPlayer player);
        /** Evidence for a failure (counters so far, why): merged under the reason in &lt;name&gt;_failed. */
        default Map<String, Object> failure(ServerPlayer player) { return Map.of(); }
        /** True when the task moves the body by teleport (a pearl): the settling that follows is its own arrival, not a lost body. */
        default boolean teleports() { return false; }
        /** Called when the task ends, however it ends: whatever it still holds (an item in use) is let go. */
        default void stop(ServerPlayer player) {}
        /** The body died of `source` (hurtSource) while the task ran; failure follows. */
        default void died(ServerPlayer player, String source) {}
        /** {@code victim} died with this body's player as its killer (vanilla kill credit) while the task ran. */
        default void killed(ServerPlayer player, LivingEntity victim) {}
        /** Movement for this tick, applied after step by the runtime with a 2-tick expiry; null releases the body. */
        default BodyRuntime.Controls controls(ServerPlayer player, int tick) { return null; }
    }

    static String typeId(Entity entity) { return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString(); }

    /**
     * What dealt the body's last damage: the direct entity's type (an evoker's fangs, an arrow, a vex), else the
     * damage kind ("fall", "magic"); null once it is too old to be this tick's. Damage the body caused itself (its
     * own splash potion) is {@code self:<id>}.
     */
    static String hurtSource(ServerPlayer player) { return hurtSource(player, player.getLastDamageSource()); }

    static String hurtSource(ServerPlayer player, net.minecraft.world.damagesource.DamageSource source) {
        if (source == null) return null;
        String id = source.getDirectEntity() != null ? typeId(source.getDirectEntity()) : source.getMsgId();
        return FightLogic.hurtKey(id, source.getEntity() == player);
    }

    /** Whether a mob of a kind that is left be until it is wronged is after a player, a body or a person. */
    static boolean angry(Entity e) {
        return afterPlayer(e) && Hostiles.WHEN_ANGRY.contains(typeId(e));
    }

    static boolean afterPlayer(Entity e) {
        return e instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() instanceof net.minecraft.world.entity.player.Player;
    }

    static boolean hostile(Entity e) { return Hostiles.isHostile(typeId(e)) || angry(e); }

    static Entity find(ServerPlayer player, JsonObject request) {
        try { return find(player, request.get("entity").getAsString()); }
        catch (RuntimeException e) { throw e instanceof BodyActions.Fail ? e : new BodyActions.Fail("not_found"); }
    }

    /** The live entity with this uuid in the body's level, or not_found. */
    static Entity find(ServerPlayer player, String uuid) {
        UUID id;
        try { id = UUID.fromString(uuid); }
        catch (RuntimeException e) { throw new BodyActions.Fail("not_found"); }
        Entity entity = player.level().getEntity(id);
        if (entity == null || !entity.isAlive()) throw new BodyActions.Fail("not_found");
        return entity;
    }

    /** Why the body may not hit target (ActionLogic.refusal), or null; allowPlayer: a commanded attack (a player may be named). */
    static String refusal(ServerPlayer body, Entity target, boolean allowPlayer) {
        boolean tamed = ActionLogic.pet(target instanceof OwnableEntity owned && owned.getOwnerReference() != null,
                target instanceof net.minecraft.world.entity.monster.Enemy);
        var other = target instanceof net.minecraft.world.entity.player.Player p ? p : null;
        return ActionLogic.refusal(target instanceof Animal,
                target instanceof net.minecraft.world.entity.monster.Enemy || target instanceof EndCrystal, tamed,
                other != null, target instanceof net.minecraft.world.entity.npc.villager.AbstractVillager, allowPlayer,
                target == body, other == null || ActionLogic.hurtable(other.isCreative(), other.isSpectator(), other.isInvulnerable()));
    }

    private static void checkReach(ServerPlayer player, Entity entity) {
        if (!player.isWithinEntityInteractionRange(entity, 0)) throw new BodyActions.Fail("out_of_reach");
        if (!player.hasLineOfSight(entity)) throw new BodyActions.Fail("no_line_of_sight");
    }

    private static void aimAt(ServerPlayer player, Entity entity) {
        Vec3 eye = player.getEyePosition(), at = entity.getBoundingBox().getCenter();
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
    }

    // ---- melee technique, shared by attack_entity and fight (rules in CombatLogic)

    static String heldId(ServerPlayer player) {
        var held = player.getMainHandItem();
        return held.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
    }

    /** The stack of `item` in the main inventory, or null. */
    static ItemStack carried(ServerPlayer player, String item) {
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item)) return stack;
        }
        return null;
    }

    private static double ticksToFull(ServerPlayer player, float scale) {
        var speed = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED);
        var id = net.minecraft.world.item.Item.BASE_ATTACK_SPEED_ID;
        var applied = speed.getModifier(id);
        double[] held = {0};
        player.getMainHandItem().forEachModifier(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                (attribute, modifier) -> { if (modifier.is(id)) held[0] += modifier.amount(); });
        return CombatLogic.ticksToFull(scale, speed.getValue(), applied == null ? 0 : applied.amount(), held[0]);
    }

    /** This tick's swing: jump for a crit, strike (sprinting to spare bystanders a sweep), or wait. */
    private static CombatLogic.Act meleeAct(ServerPlayer player, LivingEntity target, boolean inReach,
                                            boolean critWanted, boolean sweepOk) {
        float scale = player.getAttackStrengthScale(0.5f);
        double toFull = ticksToFull(player, scale);
        var kind = CombatLogic.kind(heldId(player));
        return CombatLogic.melee(inReach, scale, toFull, player.onGround(), falling(player), critHere(player),
                critWanted, kind.crits(), kind == CombatLogic.Kind.SWORD && bystanders(player, target), sweepOk);
    }

    /** One swing at full use; true when it was a crit (Player.canCriticalAttack's conditions). */
    static boolean strike(ServerPlayer player, LivingEntity target) {
        boolean crit = player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG && falling(player) && critHere(player)
                && !player.isSprinting();
        player.attack(target);
        player.swingAndResetAttackStrength(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
        player.resetAttackStrengthTicker();
        return crit;
    }

    private static boolean falling(ServerPlayer player) {
        return !player.onGround() && player.fallDistance > 0 && player.getDeltaMovement().y < 0;
    }

    /** Player.canCriticalAttack's conditions that a jump cannot fix, plus room to jump. */
    private static boolean critHere(ServerPlayer player) {
        return !player.isInWater() && !player.onClimbable() && !player.isPassenger()
                && !player.hasEffect(net.minecraft.world.effect.MobEffects.BLINDNESS)
                && (!player.onGround() || player.level().noCollision(player, player.getBoundingBox().move(0, .5, 0)));
    }

    /**
     * The line from the body to the target for CritForecast: gaps, the target's box, both velocities
     * along it, and the target's intent and reach. step: the target's move over the last tick, or null.
     */
    static CritForecast.Scene critScene(ServerPlayer player, LivingEntity target, double[] step) {
        double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ();
        double gap = Math.hypot(dx, dz), ux = gap > 1e-6 ? dx / gap : 1, uz = gap > 1e-6 ? dz / gap : 0;
        var box = target.getBoundingBox();
        var eye = player.getEyePosition();
        double hx = Math.max(0, Math.max(box.minX - eye.x, eye.x - box.maxX));
        double hz = Math.max(0, Math.max(box.minZ - eye.z, eye.z - box.maxZ));
        double half = gap - Math.hypot(hx, hz);
        var v = player.getDeltaMovement();
        boolean chasing = target instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() == player;
        boolean archer = target instanceof net.minecraft.world.entity.monster.RangedAttackMob
                && target.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem;
        double seen = step == null ? Double.NaN : step[0] * ux + step[1] * uz;
        double speed = target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        double intent = CritForecast.intent(chasing, archer, gap, Double.isNaN(seen) ? 0 : seen, speed);
        if (Double.isNaN(seen)) seen = intent;  // a new target: as it heads
        boolean melees = target instanceof net.minecraft.world.entity.monster.Enemy && !archer;
        double reach = melees ? CritForecast.mobReach(target.getBbWidth() / 2, ux, uz) : 0;
        float scale = player.getAttackStrengthScale(0.5f);
        double toFull = ticksToFull(player, scale);
        double knock = CritForecast.KNOCK
                * (1 - target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE));
        return new CritForecast.Scene(gap, half, box.minY - player.getY(), box.maxY - player.getY(),
                v.x * ux + v.z * uz, seen, intent, airTicks(target), knock, reach, toFull, player.entityInteractionRange());
    }

    /** The ticks until the target lands (0: on the ground), falling to the ground under its middle. */
    private static int airTicks(LivingEntity target) {
        if (target.onGround()) return 0;
        Vec3 feet = target.position();
        var under = target.level().clip(new ClipContext(feet, feet.add(0, -FALL_LOOK, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, target));
        return CritForecast.airTicks(feet.y - under.getLocation().y, target.getDeltaMovement().y);
    }

    /** How far under a target in the air its ground is looked for. */
    private static final double FALL_LOOK = 16;

    /** A grounded sword hit would sweep a non-hostile living thing beside the target. */
    private static boolean bystanders(ServerPlayer player, LivingEntity target) {
        for (var e : player.level().getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(1, .25, 1))) {
            if (e == player || e == target || !e.isAlive() || e instanceof net.minecraft.world.entity.monster.Enemy) continue;
            if (player.distanceToSqr(e) < 9) return true;
        }
        return false;
    }

    /**
     * One plain hit at an animal in the walk's way, as a player shoves a cow out of a gap: aimed, in reach and in sight,
     * and sprinted so a sword never sweeps the herd beside it. "" when it landed, else why not.
     */
    static String shove(ServerPlayer player, String uuid) {
        try {
            Entity target = find(player, uuid);
            String refused = refusal(player, target, false);
            if (refused != null) return refused;
            checkReach(player, target);
            aimAt(player, target);
            boolean sprinting = player.isSprinting();
            player.setSprinting(true);
            if (target instanceof LivingEntity living) strike(player, living);
            else player.attack(target);
            player.setSprinting(sprinting);
            return "";
        } catch (BodyActions.Fail fail) {
            return fail.getMessage();
        }
    }

    /** The body's pose as the terrain checks take it, on the ground. */
    static RouteMotor.Pose pose(ServerPlayer player) {
        var velocity = player.getDeltaMovement();
        return new RouteMotor.Pose(player.getX(), player.getY(), player.getZ(), velocity.x, velocity.z,
                player.getYRot(), true, player.getFoodData().getFoodLevel());
    }

    // ---- attack_entity
    /**
     * Hits one entity in reach until it dies or leaves reach (the caller walks after it).
     * Jump-crit technique as the fight's, and a sword hit never sweeps the herd round a hunted animal.
     */
    static final class AttackTask implements Task {
        final long sequence;
        final Entity target;
        final String type;
        int ticks, hits, crits;
        private boolean jump;
        /** The target's feet {x, z} a tick ago. */
        private double[] at;

        /**
         * On the ground, the body stays put: jump when a jump in place lands the crit where the target
         * will be (CritForecast), wait while one will once the cooldown is back, and with none to come
         * (it backs off, or is upon the body) take the plain full-strength hit instead.
         */
        private static CombatLogic.Act standAct(ServerPlayer player, LivingEntity target, double[] step) {
            var plan = CritForecast.plan(critScene(player, target, step), CritForecast.Ways.NONE);
            if (plan.hop() == CritForecast.Hop.STAND) return CombatLogic.Act.JUMP;
            if (plan.step() == CritForecast.Step.HOLD && plan.strikeIn() >= 0) return CombatLogic.Act.NONE;
            if (player.getAttackStrengthScale(0.5f) <= CombatLogic.STRONG) return CombatLogic.Act.NONE;
            // a grounded sword hit would sweep the herd round a hunted animal: sprint it
            return bystanders(player, target) ? CombatLogic.Act.SPRINT_STRIKE : CombatLogic.Act.STRIKE;
        }

        private AttackTask(long sequence, Entity target) {
            this.sequence = sequence; this.target = target; this.type = typeId(target);
        }

        static AttackTask start(ServerPlayer player, JsonObject request, long sequence) {
            Entity target = find(player, request);
            String refused = refusal(player, target, FightLogic.allowPlayer(request));
            if (refused != null) throw new BodyActions.Fail(refused);
            checkReach(player, target);
            String weapon = request.has("weapon") ? request.get("weapon").getAsString() : bestWeapon(player);
            if (weapon != null) BodyBuild.selectItem(player, weapon);
            else player.getInventory().setSelectedSlot(emptyHotbar(player));
            return new AttackTask(sequence, target);
        }

        @Override public String name() { return "attack_entity"; }
        @Override public long requestSequence() { return sequence; }

        @Override public String step(ServerPlayer player) {
            ticks++;
            jump = false;
            if (!target.isAlive()) return "done";
            if (ticks > ActionLogic.ATTACK_TIMEOUT_TICKS) return "timeout";
            try { checkReach(player, target); }
            catch (BodyActions.Fail fail) { return player.onGround() ? fail.getMessage() : null; }  // mid-jump: land first
            aimAt(player, target);
            if (!(target instanceof LivingEntity living)) {  // an item frame, a boat: no technique
                if (ActionLogic.shouldSwing(player.getAttackStrengthScale(0.5f))) { player.attack(target); hits++; }
                return target.isAlive() ? null : "done";
            }
            double[] step = at == null ? null : new double[] {living.getX() - at[0], living.getZ() - at[1]};
            at = new double[] {living.getX(), living.getZ()};
            var act = player.onGround() && CombatLogic.kind(heldId(player)).crits() && critHere(player)
                    ? standAct(player, living, step) : meleeAct(player, living, true, true, false);
            switch (act) {
                case JUMP -> jump = true;
                case STRIKE, SPRINT_STRIKE -> {
                    player.setSprinting(act == CombatLogic.Act.SPRINT_STRIKE);  // a sprint hit never sweeps
                    if (strike(player, living)) crits++;
                    hits++;
                }
                case NONE -> { }
            }
            return living.isAlive() ? null : "done";
        }

        @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
            if (!jump) return null;
            return new BodyRuntime.Controls("native-attack", tick, tick, tick + 2, 2, 0, 0, 0, 0, true,
                    false, false, false, false, false, false, player.getInventory().getSelectedSlot());
        }

        @Override public Map<String, Object> result(ServerPlayer player) {
            var out = new LinkedHashMap<String, Object>();
            out.put("entity", target.getUUID().toString());
            out.put("type", type);
            out.put("killed", !target.isAlive());
            // where it ended up: its drops lie there, not where the hunt first saw it
            out.put("at", java.util.List.of(target.getX(), target.getY(), target.getZ()));
            out.put("ticks", ticks);
            out.put("hits", hits);
            out.put("crits", crits);
            return out;
        }
    }

    // ---- fight
    /**
     * The fight motor: per tick it picks the target and carries out the tactic Python chose
     * (CombatLogic: crit melee, spear poke, creeper hit-and-back, bow snipe, hunt).
     * Docs: docs/COMBAT.md.
     */
    static final class FightTask implements Task {
        final long sequence;
        final FightLogic.Params params;
        final CombatLogic.Tactic tactic;
        final java.util.function.Function<ServerPlayer, RouteGeometry.Reader> reader;
        final UUID requested;
        /** The requested target is a player the owner commanded the body to attack: checked each tick (a mode change ends it). */
        boolean commandedPlayer;
        int ticks, hits, crits, shots;
        /** Targets that died with the body as their killer (FightLogic.Kills). */
        final FightLogic.Kills kills = new FightLogic.Kills();
        /** The damage the body took, by source; from the first tick's health. */
        private FightLogic.Hurt hurt;
        /** Where the requested target died (its drops lie there, a hunt collects them), or null. */
        private java.util.List<Double> diedAt;
        /** The end crystal the fight was sent to shoot, or null: not a living thing, so it is never in the candidates. */
        private EndCrystal crystal;
        /** The radius the fight looks in: params.radius widened to the tactic's stand-off band (FightLogic.reach). */
        final int reach;
        /** Health the targets lost while targeted (arrows land ticks after the shot, so it is read per tick). */
        double damage;
        private LivingEntity tracked;
        /** The foe last struck: still the body's own past the fight's radius (FightLogic.unfinished), or null. */
        private java.util.UUID struck;
        private float trackedHealth;
        /** The foes already in its face when a ranged fight began: the planner chose this fight knowing of them. */
        private java.util.Set<String> pressers;
        /** Chase: a walk round what blocks the straight step (FightLogic.chase); null while the step is open. */
        static final int CHASE_REPLAN = 20, CHASE_RETRY = 10;
        static final double CHASE_RANGE = 2.5;  // across: a melee hit lands from here
        static final int STRAIGHT = 6;  // across: the fight looks for the straight walk in again from here
        private java.util.List<double[]> chase;
        private int chaseIndex, chasedTick, nextChase;
        private double[] chasedAt;
        /** No chase path since this tick (-1: a path, or in reach), the target this far off then (FightLogic.noPath). */
        private int noPathSince = -1;
        private double noPathAt;
        /** No arrow's flight to the crystal is clear since this tick (-1: one is; CombatLogic.shotBlocked). */
        private int noShotSince = -1;
        /** The last failed search, for the failure's evidence: from, to, cells reached, the start's four exits. */
        private Map<String, Object> lostPath;
        /** hit_and_back after a hit, poke from a swelling creeper: backing off until its swell is gone. */
        private boolean retreating;
        /** Flee: the escape's heading kept between ticks, the tick of the last flee step, flees begun. */
        private int fleeHeading = -1, fleeTick = -2, flees;
        /** Leaving a damaging cloud: the heading kept between ticks, and the tick of the last step out. */
        private int cloudHeading = -1, cloudTick = -2;
        /** The first FLEE_LOG flee starts (fleeStart), reported as the result's flee_log. */
        static final int FLEE_LOG = 8;
        private final java.util.List<Map<String, Object>> fleeLog = new java.util.ArrayList<>();
        /** The mobs this tick ({x, z}), steered away from by a flee. */
        private final java.util.List<double[]> around = new java.util.ArrayList<>();
        /** The mobs the fight sees this tick (a raised shield answers any of them, not just the target). */
        private final java.util.List<LivingEntity> near = new java.util.ArrayList<>();
        /** Times the shield went up, and ticks it was up. */
        private int raises, blockTicks, braced;
        /** Poke: the eye-to-box gap a tick ago (NaN for a new target), to lead the band by its closing. */
        private double lastEye = Double.NaN;
        /** The nearest the target came (feet to feet), the fuse margin's evidence. */
        private double closest = Double.POSITIVE_INFINITY;
        /** Set by step for controls: forward (-1 back, 0, 1), jump, sprint. A draw is an item use of its own. */
        private double forward;
        private boolean jump, sprint;
        /** The keys held until the body lands, from the hop, the step or the strike that began the flight; null: none. */
        private record Keys(int forward, boolean sprint) {}
        private Keys air;
        /** Whether there was level room behind the body when it last stood in a crit melee. */
        private boolean roomBehind;
        /** The target closes faster than this body backs off while its weapon charges: run, shield down. */
        private boolean outrun;
        /** The tracked target's feet {x, z} a tick ago (null: new target), and its step since ({dx, dz}). */
        private double[] targetAt, targetStep;
        /** Health the tracked target lost since the last tick (a charge hit lands in the player's own tick). */
        private double dealtNow;
        /** The tracked target died since the last look (killed): its killing blow, read from the death. */
        private double killingBlow;
        private boolean trackedDied;
        /** The foes knocked off with wind charges. */
        private final WindPusher pusher;
        /** Lance: the melee weapon has the target (LanceLogic hands back only far out). */
        private boolean lanceMelee;
        /** Lance evidence: ticks per move, and the first FLEE_LOG charge hits (tick, eye gap, last move). */
        private final Map<String, Integer> lanceMoves = new java.util.TreeMap<>();
        private final java.util.List<Map<String, Object>> chargeLog = new java.util.ArrayList<>();
        private LanceLogic.Move lastLance;
        /** Lunge evidence: jabs whose push the game fired (and carried the body), and jabs held back from one. */
        private int lunges, lungesHeld;
        /** Loyalty throws let go, and times the trident was back in hand after one. */
        private int tridentThrows, tridentReturns;
        private boolean tridentOut;

        private FightTask(long sequence, FightLogic.Params params, CombatLogic.Tactic tactic, UUID requested,
                          java.util.function.Function<ServerPlayer, RouteGeometry.Reader> reader) {
            this.sequence = sequence; this.params = params; this.tactic = tactic; this.requested = requested;
            this.reader = reader;
            this.pusher = new WindPusher(reader);
            this.reach = FightLogic.reach(params.radius(), tactic.keepMax());
        }

        /** The death's own source: the last tick's damage source may be gone by the time the death is seen. */
        @Override public void died(ServerPlayer player, String source) {
            if (hurt == null) hurt = new FightLogic.Hurt(player.getMaxHealth());
            hurt.seen(0, source);
        }

        /** Adds what the tracked target lost since the last look (its killing blow too); a dead one is let go. */
        private void account(ServerPlayer player) {
            if (hurt == null) hurt = new FightLogic.Hurt(player.getHealth());
            hurt.seen(player.getHealth(), hurtSource(player));
            dealtNow = killingBlow;
            killingBlow = 0;
            if (tracked != null && !trackedDied) {
                dealtNow += FightLogic.dealt(trackedHealth, tracked.getHealth());
                trackedHealth = tracked.getHealth();
            }
            damage += dealtNow;
            if (tracked != null && (trackedDied || !tracked.isAlive())) tracked = null;
            trackedDied = false;
        }

        /**
         * A target died with this body as its killer, heard from the death itself. The tracked one's killing blow is
         * read now, while its health is still 0: a Carpet player is back at 20 once its die() returns.
         */
        @Override public void killed(ServerPlayer player, LivingEntity victim) {
            if (victim == tracked && !trackedDied) {
                killingBlow += FightLogic.dealt(trackedHealth, victim.getHealth());
                trackedHealth = victim.getHealth();
                trackedDied = true;
            }
            if (kills.died(victim.getUUID().toString(), typeId(victim)) && victim.getUUID().equals(requested))
                diedAt = java.util.List.of(victim.getX(), victim.getY(), victim.getZ());
        }

        private void track(LivingEntity target) {
            if (target != tracked) {
                tracked = target;
                trackedDied = false;  // the death was the last target's (its blow stays in killingBlow)
                trackedHealth = target.getHealth();
                lastEye = Double.NaN;
                targetAt = null;
            }
            targetStep = targetAt == null ? null : new double[] {target.getX() - targetAt[0], target.getZ() - targetAt[1]};
            targetAt = new double[] {target.getX(), target.getZ()};
        }

        static FightTask start(ServerPlayer player, JsonObject request, long sequence,
                               java.util.function.Function<ServerPlayer, RouteGeometry.Reader> reader) {
            var params = FightLogic.parse(request);
            var tactic = CombatLogic.parseTactic(request);
            UUID requested = null;
            boolean commandedPlayer = false;
            EndCrystal crystal = null;
            if (params.entity() != null) {
                Entity target = find(player, request);
                boolean commanded = FightLogic.allowPlayer(request);
                String refused = refusal(player, target, commanded);
                if (refused != null) throw new BodyActions.Fail(refused);
                requested = target.getUUID();
                if (target instanceof EndCrystal shot) crystal = shot;
                commandedPlayer = commanded && target instanceof net.minecraft.world.entity.player.Player;
            }
            var task = new FightTask(sequence, params, tactic, requested, reader);
            task.commandedPlayer = commandedPlayer;
            task.crystal = crystal;
            task.holdWeapon(player, params.weapon());
            return task;
        }

        @Override public String name() { return "fight"; }
        @Override public long requestSequence() { return sequence; }

        /**
         * Hold the requested weapon while carried, else the best one; re-picks after a break. A fresh draw has no
         * charge: the game empties it on its next tick, and a plan made on the old weapon's starts a worthless hop.
         */
        private void holdWeapon(ServerPlayer player, String weapon) {
            boolean carried = false;
            if (weapon != null) {
                var inv = player.getInventory();
                for (int i = 0; i < 36 && !carried; i++)
                    carried = !inv.getItem(i).isEmpty()
                            && BuiltInRegistries.ITEM.getKey(inv.getItem(i).getItem()).toString().equals(weapon);
            }
            String desired = FightLogic.desiredWeapon(weapon, carried, bestWeapon(player));
            if (!FightLogic.needsReselect(heldId(player), desired)) return;
            if (desired != null) BodyBuild.selectItem(player, desired);
            else player.getInventory().setSelectedSlot(emptyHotbar(player));
            player.resetAttackStrengthTicker();
        }

        private void addMob(ServerPlayer player, LivingEntity living, String type,
                            java.util.List<FightLogic.Mob> candidates, java.util.Map<String, LivingEntity> entities) {
            double distance = Math.sqrt(player.distanceToSqr(living));
            candidates.add(FightLogic.seen(living.getUUID().toString(), type, living.getX(), living.getY(), living.getZ(),
                    new double[] {player.getX(), player.getY(), player.getZ()}, launchedFrom,
                    distance <= Math.max(reach, FightLogic.UNFINISHED) && player.hasLineOfSight(living)));
            entities.put(living.getUUID().toString(), living);
        }

        @Override public String step(ServerPlayer player) {
            ticks++;
            forward = 0; jump = false; sprint = false;
            account(player);
            String end = FightLogic.endReason(player.getHealth(), finishesCharge(player) ? 0 : params.floor(), ticks, params.maxTicks(),
                    flying != null || WindLogic.lifted(smashing == Smash.LAUNCH, smashing == Smash.AIR, launch) || finishesDraw(player));
            if (end != null) return end;
            var candidates = new java.util.ArrayList<FightLogic.Mob>();
            var entities = new java.util.HashMap<String, LivingEntity>();
            var box = player.getBoundingBox().move(0, launchedFrom == null ? 0 : launchedFrom - player.getY(), 0)
                    .inflate(Math.min(reach, FightLogic.MAX_REACH), FightLogic.MAX_DY, Math.min(reach, FightLogic.MAX_REACH));
            for (Entity e : player.level().getEntities(player, box)) {
                if (!(e instanceof LivingEntity living) || !living.isAlive()) continue;
                String type = typeId(e);
                if (!hostile(e) && !e.getUUID().equals(requested)) continue;
                addMob(player, living, type, candidates, entities);
            }
            if (requested != null && !entities.containsKey(requested.toString())
                    && player.level().getEntity(requested) instanceof LivingEntity living && living.isAlive())
                addMob(player, living, typeId(living), candidates, entities);
            if (struck != null && !entities.containsKey(struck.toString())
                    && player.level().getEntity(struck) instanceof LivingEntity living && living.isAlive())
                addMob(player, living, typeId(living), candidates, entities);
            pusher.watch(player, ticks);
            // a lit creeper it cannot run from is pushed off before the fight is left for it
            if (smashing != Smash.LAUNCH && smashing != Smash.AIR && smashing != Smash.FLY
                    && pusher.push(player, ticks, java.util.List.copyOf(entities.values()), this::pushable)) return null;
            if (FightLogic.avoid(candidates, CombatLogic.fightsCreepers(tactic), params.neverEngage())) return "avoid";
            if (smashing != Smash.LAUNCH && smashing != Smash.AIR && smashing != Smash.FLY && flying == null
                    && leaveCloud(player)) return null;
            if (crystal != null) return shootCrystal(player);
            if (pressed(candidates, entities)) { stopDraw(player); return "pressed"; }
            if (diedAt != null && flying == null && FightLogic.casterLeft(candidates, reach, params.neverEngage())) { stopDraw(player); return "done"; }
            String asked = requested == null ? null : requested.toString();
            boolean scratch = entities.values().stream().noneMatch(e -> e instanceof net.minecraft.world.entity.monster.Vex
                    && ShieldLogic.outweighs(blow(player, e), player.getHealth()));
            var pick = FightLogic.pick(asked, FightLogic.pastVexes(asked, candidates, scratch), reach, params.neverEngage());
            if (pick == null && struck != null) pick = FightLogic.unfinished(struck.toString(), candidates, params.neverEngage());
            // a flight up is the fight's own: the foe is out of sight and range from there, and the flight holds it
            boolean held = flying != null && flyTarget != null && flyTarget.isAlive();
            if (pick == null && !held) { stopDraw(player); return "done"; }
            LivingEntity target = held ? flyTarget : entities.get(pick.uuid());
            if (commandedPlayer && target.getUUID().equals(requested) && refusal(player, target, true) != null) {
                stopDraw(player);
                return "invulnerable";  // it went creative or spectator, or became invulnerable
            }
            track(target);
            if (targetStep != null) {
                double share = paced ? RUN_SMOOTHING : 1;  // the first step seen stands for those before it
                runX += (targetStep[0] - runX) * share;
                runZ += (targetStep[1] - runZ) * share;
                double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.max(1e-6, Math.hypot(dx, dz));
                double off = (targetStep[0] * dx + targetStep[1] * dz) / flat;
                fleeing += (off - fleeing) * (paced ? WindLogic.FLEE_SMOOTHING : 1);
                paced = true;
            }
            around.clear();
            near.clear();
            for (var e : entities.values()) { around.add(new double[] {e.getX(), e.getZ()}); near.add(e); }
            double distance = Math.sqrt(player.distanceToSqr(target));
            closest = Math.min(closest, distance);
            if (noPathSince >= 0) {
                // no walk to it: hold and let it come; one that keeps off is left to the guard
                String call = FightLogic.noPath(noPathSince, noPathAt, ticks, distance);
                if ("closing".equals(call)) { noPathSince = ticks; noPathAt = distance; }
                else if ("unreachable".equals(call)) { stopDraw(player); return "unreachable"; }
            }
            if (surge(player, target)) return null;
            if (dodgeFangs(player)) return null;
            if (sweepCrowd(player, target)) return null;
            if (lancePass(player, target)) return null;
            if (pushPass(player, target)) return null;
            switch (tactic.style()) {
                case "snipe" -> {
                    if (brace(player)) return null;
                    if (CombatLogic.snipeClose(distance, tactic.melee() != null)) {
                        stopDraw(player);
                        // a spear is no sword: it stabs, from its own reach
                        if (CombatLogic.kind(tactic.melee()) == CombatLogic.Kind.SPEAR) {
                            lowerShield(player);
                            poke(player, target, tactic.melee(), LanceLogic.JAB_KEEP_MIN, LanceLogic.JAB_KEEP_MAX);
                        } else melee(player, target, tactic.melee());
                    }
                    else { lowerShield(player); snipe(player, target, distance); }
                }
                case "poke" -> { lowerShield(player); poke(player, target); }
                case "lance" -> lance(player, target, distance);  // it lowers the shield itself, while the spear is out
                case "hit_and_back" -> hitAndBack(player, target, distance);
                case "throw" -> throwTrident(player, target, distance);
                case "smash" -> smash(player, target);
                case "kite" -> kite(player, target);
                case "deflect" -> { if (!standForFireballs(player, target)) return "unreachable"; }
                default -> melee(player, target, params.weapon());  // melee and hunt
            }
            return null;
        }

        /** A Riptide trident in water or rain closes in on a foe that is far to walk to ({@link Surger}); true while it has the body. */
        private boolean surge(ServerPlayer player, LivingEntity target) {
            boolean closes = switch (tactic.style()) {
                case "melee", "lance" -> true;
                case "smash" -> smashing == Smash.CLOSE_IN || smashing == Smash.OVER;
                default -> false;
            };
            var hands = new LiveTide.Hands(player, target);
            boolean may = closes && flying == null && player.isInWaterOrRain() && !player.isPassenger()
                    && !(target instanceof net.minecraft.world.entity.monster.Creeper)
                    && FightLogic.withinLeash(params.anchor(), params.leash(), (int) Math.floor(target.getX()), target.getY(), (int) Math.floor(target.getZ()));
            double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.max(1e-6, Math.hypot(dx, dz));
            double ux = dx / flat, uz = dz / flat;
            var v = player.getDeltaMovement();
            var from = new Surge.From(player.getX(), player.getY(), player.getZ(), v.x * ux + v.z * uz, v.y, player.onGround());
            var foe = new Surge.Foe(ux, uz, flat, target.getY() - player.getY(), target.getBbWidth() / 2, target.getBbHeight(),
                    targetStep == null ? 0 : targetStep[0] * ux + targetStep[1] * uz);
            if (!surger.tick(geometry(player), from, foe, may ? hands.level() : 0, may, player.isAutoSpinAttack(), hands)) return false;
            air = null;
            chase = null;
            leaping = false;
            return true;
        }
        private final Surger surger = new Surger();

        /** Whether a melee foe has closed in since this ranged fight began (FightLogic.pressing); never in a hunt or a flight. */
        private boolean pressed(java.util.List<FightLogic.Mob> candidates, Map<String, LivingEntity> entities) {
            if (requested == null || flying != null || !("snipe".equals(tactic.style()) || "throw".equals(tactic.style())))
                return false;
            LivingEntity aim = entities.get(requested.toString());
            if (aim == null || !(aim instanceof net.minecraft.world.entity.player.Player || Hostiles.isHostile(typeId(aim)))) return false;
            var now = FightLogic.pressing(requested.toString(), candidates, params.neverEngage());
            if (pressers == null) { pressers = now; return false; }
            return !pressers.containsAll(now);
        }

        /** Whether a foe may be knocked into the void, lava or a drop: not in a hunt, which wants what it leaves. */
        private boolean pushable(LivingEntity foe) {
            return !"hunt".equals(tactic.style()) && !params.neverEngage().contains(typeId(foe));
        }

        // -- techniques (rules in CombatLogic; game facts in COMBAT_MECHANICS_26.3.md)

        private boolean inReach(ServerPlayer player, Entity target) {
            return player.isWithinEntityInteractionRange(target, 0) && player.hasLineOfSight(target);
        }

        /**
         * The off-hand shield (ShieldLogic): up while a melee mob would reach the body before a late raise blocks,
         * down the tick a strike is ready in reach. One an axe disabled is on cooldown: none until it ends.
         */
        private void guard(ServerPlayer player, boolean reach, boolean biteDue) {
            ItemStack off = player.getOffhandItem();
            boolean shield = shieldReady(player);
            boolean blocking = shielded(player);
            if (blocking) blockTicks++;
            boolean strike = ShieldLogic.strikes(reach && player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG, biteDue);
            switch (ShieldLogic.act(shield, blocking, strike, biteDue || shield && !outrun && meleeThreat(player))) {
                case RAISE -> { player.gameMode.useItem(player, player.level(), off, InteractionHand.OFF_HAND); raises++; }
                case LOWER -> player.stopUsingItem();
                case HOLD, NONE -> { }
            }
        }

        private static boolean shieldReady(ServerPlayer player) {
            ItemStack off = player.getOffhandItem();
            return off.has(DataComponents.BLOCKS_ATTACKS) && !player.getCooldowns().isOnCooldown(off);
        }

        /**
         * The foe whose blow on this body is due, to meet behind the shield, or null: a ravager's bite in reach, else
         * the nearest vex coming in on its charge. A hop under way is finished first (its strike lands well inside the
         * recovery it was started in).
         */
        private LivingEntity biting(ServerPlayer player) {
            if (!shieldReady(player) || !player.onGround() && !shielded(player)) return null;
            LivingEntity ravager = ravagerBiting(player);
            return ravager != null ? ravager : vexCharging(player);
        }

        private static LivingEntity nearer(ServerPlayer player, LivingEntity a, LivingEntity b) {
            return a == null || player.distanceToSqr(b) < player.distanceToSqr(a) ? b : a;
        }

        /** While shooting: the draw is dropped and the shield met with a charging vex (biting); true while it is. */
        private boolean brace(ServerPlayer player) {
            var biter = biting(player);
            if (biter == null) return false;
            stopDraw(player);
            aim(player, biter);
            guard(player, false, true);
            return true;
        }

        /** The heading out of the fangs under way, or -1. */
        private int fangWay = -1;

        /** Steps off a line of fangs about to bite (FangLogic); true while it does. Mid-hop there is no stepping: it lands first. */
        private boolean dodgeFangs(ServerPlayer player) {
            if (flying != null || !player.onGround()) return false;
            var fangs = new java.util.ArrayList<double[]>();
            for (var f : player.level().getEntitiesOfClass(net.minecraft.world.entity.projectile.EvokerFangs.class,
                    player.getBoundingBox().inflate(3, 1, 3)))
                fangs.add(new double[] {f.getX() - player.getX(), f.getZ() - player.getZ()});
            if (!FangLogic.bites(fangs)) { fangWay = -1; return false; }
            boolean[] open = new boolean[FangLogic.DX.length];
            for (int i = 0; i < open.length; i++) open[i] = stepCode(player, FangLogic.DX[i], FangLogic.DZ[i]) == 1;
            fangWay = FangLogic.way(fangs, open, fangWay);
            if (fangWay < 0) return false;
            stopDraw(player);
            lowerShield(player);
            BodyBuild.aim(player, FightLogic.yaw(FangLogic.DX[fangWay], FangLogic.DZ[fangWay]), 0);
            forward = 1;
            sprint = true;
            return true;
        }

        /** The nearest vex on its charge at this body and due before a later raise blocks (ShieldLogic.chargeDue), or null. */
        private LivingEntity vexCharging(ServerPlayer player) {
            LivingEntity best = null;
            for (var e : near) {
                if (heavier(player, e)) return null;
                if (!(e instanceof net.minecraft.world.entity.monster.Vex v) || !v.isCharging() || v.getTarget() != player) continue;
                Vec3 to = player.getEyePosition().subtract(v.position());
                double closing = to.lengthSqr() < 1e-6 ? 0 : v.getDeltaMovement().dot(to.normalize());
                if (ShieldLogic.chargeDue(gap(player, v), closing) && ShieldLogic.outweighs(blow(player, v), player.getHealth()))
                    best = nearer(player, best, v);
            }
            return best;
        }

        /** What a mob's blow costs the body now: its attack at this difficulty, after armor and its enchantments. */
        private static double blow(ServerPlayer player, LivingEntity mob) {
            var level = player.level();
            var source = level.damageSources().mobAttack(mob);
            float raw = (float) mob.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
            raw = switch (level.getDifficulty()) {
                case PEACEFUL -> 0;
                case EASY -> Math.min(raw / 2 + 1, raw);
                case NORMAL -> raw;
                case HARD -> raw * 1.5f;
            };
            float worn = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(player, raw, source, player.getArmorValue(),
                    (float) player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS));
            return net.minecraft.world.damagesource.CombatRules.getDamageAfterMagicAbsorb(worn,
                    EnchantmentHelper.getDamageProtection(level, player, source));
        }

        /** Whether a walker is near enough to land its blow on a body standing behind the shield for a vex: that one is moved off from. */
        private static boolean heavier(ServerPlayer player, LivingEntity e) {
            return Profiles.presses(typeId(e)) && swings(e) && player.distanceTo(e) <= Profiles.pressRange(typeId(e));
        }

        private LivingEntity ravagerBiting(ServerPlayer player) {
            boolean close = false;
            for (var e : near) {
                if (!(e instanceof net.minecraft.world.entity.monster.Ravager r) || r.getTarget() != player
                        || !bitesSoon(player, r)) continue;
                close = true;
                if (r.getAttackTick() > 0 || r.getStunnedTick() > 0) braced = 0;
                if (ShieldLogic.biteDue(r.getAttackTick(), r.getStunnedTick(), r.getRoarTick(), braced)) {
                    braced++;
                    return r;
                }
            }
            if (!close) braced = 0;
            return null;
        }

        /** Fighting a crowd (CrowdLogic): since when the sword is full with nobody in reach, the way back held, ticks and swings of it. */
        private boolean crowded;
        private int crowdReady, crowdWay = -1, crowdTicks, crowdSwings;

        /**
         * Several hand-to-hand mobs near and a Sweeping Edge sword carried: back away from them all while it charges and
         * sweep the bunch (CrowdLogic). True while it does; a hunt, a flight, a stand-off and a creeper near are not for it.
         */
        private boolean sweepCrowd(ServerPlayer player, LivingEntity target) {
            boolean was = crowded;
            crowded = false;
            String style = tactic.style();
            if (flying != null || smashing == Smash.LAUNCH || smashing == Smash.AIR || smashing == Smash.FLY
                    || style.equals("hunt") || style.equals("kite") || style.equals("hit_and_back")
                    || target instanceof net.minecraft.world.entity.player.Player) return false;
            var distances = new java.util.ArrayList<Double>();
            var mobs = new java.util.ArrayList<double[]>();
            var foes = new java.util.ArrayList<LivingEntity>();
            LivingEntity nearest = null;
            for (var e : near) {
                double d = player.distanceTo(e);
                if (e instanceof net.minecraft.world.entity.monster.Creeper && d <= CrowdLogic.KEEP) return false;
                if (d <= CrowdLogic.NEAR) foes.add(e);
                if (!Profiles.presses(typeId(e)) || !swings(e) || Math.abs(e.getY() - player.getY()) > 2) continue;
                distances.add(d);
                mobs.add(new double[] {e.getX(), e.getZ()});
                if (nearest == null || d < player.distanceTo(nearest)) nearest = e;
            }
            if (!CrowdLogic.crowd(distances, was)) return false;
            String sword = sweeper(player);
            if (sword == null) return false;
            crowded = true;
            crowdTicks++;
            if (!was) { crowdReady = 0; crowdWay = -1; }
            stopDraw(player);
            air = null;
            chase = null;
            leaping = false;
            noPathSince = -1;
            holdWeapon(player, sword);
            var biter = biting(player);
            if (biter != null) {  // a ravager's bite is still met behind the shield
                aim(player, biter);
                guard(player, false, true);
                return true;
            }
            lowerShield(player);
            var boxes = new java.util.ArrayList<CrowdLogic.Foe>();
            for (var e : foes) {
                var b = e.getBoundingBox();
                boxes.add(new CrowdLogic.Foe(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, player.distanceToSqr(e),
                        inReach(player, e), e.getHealth()));
            }
            float scale = player.getAttackStrengthScale(0.5f);
            int at = CrowdLogic.swing(boxes);
            if (scale > CombatLogic.STRONG && at >= 0) {
                crowdReady = 0;
                crowdSwings++;
                aim(player, foes.get(at));
                player.setSprinting(false);
                strike(player, foes.get(at));
                return true;
            }
            crowdReady = scale > CombatLogic.STRONG ? crowdReady + 1 : 0;
            aim(player, nearest);
            switch (CrowdLogic.move(scale > CombatLogic.STRONG ? 0 : ticksToFull(player, scale), player.distanceTo(nearest), crowdReady)) {
                case BACK -> backFrom(player, mobs);
                case CLOSE -> walk(player, nearest, 1);
                case HOLD -> { }
            }
            return true;
        }

        /** Charging with a lone spear and running off again (LancePass): the last move, the way run and when it was picked. */
        private LancePass.Move pass;
        private int passWay = -1, passAt = -100;
        /** When the spear last touched the nearest one: fast enough or not, no other touch counts until its cooldown is over. */
        private int passTouch = -100;
        private UUID passTouched;
        /** The health of everybody near a tick ago: a charge hurts all it crosses, not only the target. */
        private final Map<UUID, Float> passHealth = new java.util.HashMap<>();

        /**
         * Mobs that fight hand to hand near and nothing but a spear to meet them with: charge, run from them all, turn and
         * charge again (LancePass). True while it does; a creeper near, a player and a body that cannot sprint are not for it.
         */
        private boolean lancePass(ServerPlayer player, LivingEntity target) {
            var was = pass;
            pass = null;
            int cut = 0;
            for (var e : near) {
                Float before = passHealth.get(e.getUUID());
                if (before != null && e.getHealth() < before && e.getLastHurtByMob() == player) cut++;
            }
            passHealth.clear();
            for (var e : near) passHealth.put(e.getUUID(), e.getHealth());
            if (!"lance".equals(tactic.style()) || tactic.melee() != null || flying != null || player.isInWater() || player.isPassenger()
                    || !EscapeLogic.sprint(player.getFoodData().getFoodLevel())
                    || target instanceof net.minecraft.world.entity.player.Player) return false;
            var stack = spearStack(player);
            var kinetic = stack == null ? null : stack.get(DataComponents.KINETIC_WEAPON);
            if (kinetic == null) return false;
            LivingEntity nearest = null;
            double pace = 0;
            for (var e : near) {
                double d = player.distanceTo(e);
                if (e instanceof net.minecraft.world.entity.monster.Creeper && d <= CrowdLogic.KEEP) return false;
                if (d > LancePass.NEAR || !Profiles.presses(typeId(e)) || !swings(e) || Math.abs(e.getY() - player.getY()) > 2) continue;
                double speed = e.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
                pace = Math.max(pace, speed * speed / (1 - CritForecast.GROUND_DRAG));
                nearest = nearer(player, nearest, e);
            }
            // nobody presses: an archer on foot is charged too
            boolean shooter = nearest == null;
            if (shooter) {
                if (Profiles.presses(typeId(target)) || target instanceof net.minecraft.world.entity.monster.Creeper || !target.onGround() && target.isNoGravity()
                        || Math.abs(target.getY() - player.getY()) > 2 || !player.hasLineOfSight(target)) return false;
                nearest = target;
            }
            holdWeapon(player, BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            boolean using = player.isUsingItem() && player.getUseItem().get(DataComponents.KINETIC_WEAPON) != null;
            boolean hit = using && cut > 0;
            if (hit) hits += cut;
            int window = kinetic.damageConditions().map(KineticWeapon.Condition::maxDurationTicks).orElse(0);
            int held = using ? player.getTicksUsingItem() : 0;
            double eye = shooter ? alongTo(player, nearest) : Math.sqrt(nearest.getBoundingBox().distanceToSqr(player.getEyePosition()));
            lookAway(player, together(player, 2));
            Vec3 to = nearest.position().subtract(player.position()).multiply(1, 0, 1).normalize();
            // what the game will find as this tick runs: the body where it stands now, the spear a tick on
            if (!nearest.getUUID().equals(passTouched)) { passTouched = nearest.getUUID(); passTouch = -100; }
            int cooling = passTouch + kinetic.contactCooldownTicks() - ticks;
            double fast = kinetic.damageConditions().map(KineticWeapon.Condition::minRelativeSpeed).orElse(0f) / 20;
            double coming = -nearest.getKnownSpeed().dot(to);
            var view = new LancePass.View(was, eye, player.getKnownSpeed().dot(to), coming, pace,
                    player.onGround(), Math.max(0, Math.max(kinetic.delayTicks() - held, cooling)), fast, hit,
                    shooter ? !player.onGround() || stepCode(player, -to.x, -to.z) == 1 : passWay >= 0);
            pass = shooter ? LancePass.decideShooter(view) : LancePass.decide(view);
            boolean low = !shooter || LancePass.low(view);
            if (using && low && held >= kinetic.delayTicks() && cooling <= 0 && LancePass.touches(eye, view.speed())
                    && (pass == LancePass.Move.CHARGE || pass == LancePass.Move.WAIT)) passTouch = ticks;
            lanceMoves.merge("pass_" + pass.name().toLowerCase(), 1, Integer::sum);
            air = null;
            noPathSince = -1;
            if (pass == LancePass.Move.JAB) {
                if (using) player.stopUsingItem();
                lowerShield(player);
                poke(player, nearest, BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), LanceLogic.JAB_KEEP_MIN, LanceLogic.JAB_KEEP_MAX);
                return true;
            }
            lowerShield(player);
            if (using && held >= kinetic.delayTicks() + window - 2) { player.stopUsingItem(); using = false; }
            if (!using) useHeld(player);
            if (pass == LancePass.Move.WAIT) {
                aimLevel(player, nearest);
                if (!low) player.setXRot(POINT_UP);
                return true;
            }
            if (pass == LancePass.Move.BACK) {
                aimLevel(player, nearest);
                walk(player, nearest, -1);
                player.setXRot(POINT_UP);
                return true;
            }
            if (pass == LancePass.Move.CHARGE) {
                aimLevel(player, nearest);
                if (player.onGround()) approach(player, nearest);
                else forward = 1;  // in the hop: on along the look
                sprint = true;
                if (shooter && forward > 0 && player.onGround() && LancePass.leap(view)) jump = true;
                if (!low) player.setXRot(POINT_UP);
                return true;
            }
            runOff(player, pace);
            return true;
        }

        /**
         * The gap to a mob's box along the level line to its middle, the way the spear points. A box met at an angle is
         * farther off that way than its nearest corner, and a jump measured to the corner fell short (traced).
         */
        private static double alongTo(ServerPlayer player, LivingEntity target) {
            var box = target.getBoundingBox();
            Vec3 eye = player.getEyePosition();
            Vec3 at = new Vec3(target.getX(), Math.clamp(eye.y, box.minY + .2, Math.max(box.minY + .2, box.maxY - .2)), target.getZ());
            return box.clip(eye, at).map(eye::distanceTo).orElseGet(() -> Math.sqrt(box.distanceToSqr(eye)));
        }

        /** The look's tilt with the spear held up over everybody's head (LancePass.low). */
        private static final float POINT_UP = -80;

        /** The way off from everybody near, looked at anew every few ticks. */
        private void lookAway(ServerPlayer player, Kite.Ground ground) {
            if (!player.onGround() || ticks - passAt < KITE_LOOK && passWay >= 0) return;
            var foes = near.stream().map(e -> new double[] {e.getX(), e.getZ()}).toList();
            passWay = Kite.way(player.getX(), player.getZ(), foes, EscapeLogic.DX, EscapeLogic.DZ, ground, passWay);
            passAt = ticks;
        }

        /** One tick of the run along that way; `pace`: the fastest one behind. */
        private void runOff(ServerPlayer player, double pace) {
            chase = null;
            forward = 1;
            sprint = true;
            if (!player.onGround()) {
                // a blow struck in a hop left the look on its mob: the push of the rest of the hop would be toward it
                if (passWay >= 0) BodyBuild.aim(player, FightLogic.yaw(EscapeLogic.DX[passWay], EscapeLogic.DZ[passWay]), 0);
                else forward = 0;
                return;
            }
            int way = passWay;
            var steer = EscapeTask.turn(player, EscapeTask.look(pose(player), geometry(player), safe -> way >= 0 && safe[way] ? way : -1));
            if (steer.heading() < 0) { passWay = -1; forward = 0; return; }
            sprint = steer.sprint();
            var move = player.getKnownSpeed();
            double dx = EscapeLogic.DX[way], dz = EscapeLogic.DZ[way], along = (move.x * dx + move.z * dz) / Math.hypot(dx, dz);
            jump = steer.jump() && (LancePass.leaps(pace) && PushPass.hops(along) || stepCode(player, dx, dz) == 2);
        }

        /** Ticks per move of the fight with several fast mobs, for the result. */
        private final Map<String, Integer> pushMoves = new java.util.TreeMap<>();

        /**
         * Several mobs as fast as the body: hit the nearest at a sprint, run while the weapon charges, turn (PushPass). True
         * while it does; a creeper near, a player, and a body that cannot sprint are not for it.
         */
        private boolean pushPass(ServerPlayer player, LivingEntity target) {
            if (!"melee".equals(tactic.style()) || flying != null || player.isInWater() || player.isPassenger()
                    || !EscapeLogic.sprint(player.getFoodData().getFoodLevel())
                    || target instanceof net.minecraft.world.entity.player.Player) return false;
            LivingEntity nearest = null;
            var paces = new java.util.ArrayList<Double>();
            for (var e : near) {
                double d = player.distanceTo(e);
                if (e instanceof net.minecraft.world.entity.monster.Creeper && d <= CrowdLogic.KEEP) return false;
                if (d > PushPass.NEAR || !Profiles.presses(typeId(e)) || !swings(e) || Math.abs(e.getY() - player.getY()) > 2) continue;
                double speed = e.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
                paces.add(speed * speed / (1 - CritForecast.GROUND_DRAG));
                nearest = nearer(player, nearest, e);
            }
            if (!PushPass.fits(paces) || biting(player) != null) return false;
            holdWeapon(player, params.weapon());
            lowerShield(player);
            lookAway(player, together(player, 1));
            double pace = java.util.Collections.max(paces);
            float scale = player.getAttackStrengthScale(0.5f);
            double eye = Math.sqrt(nearest.getBoundingBox().distanceToSqr(player.getEyePosition()));
            double coming = -nearest.getKnownSpeed().dot(nearest.position().subtract(player.position()).multiply(1, 0, 1).normalize());
            var move = PushPass.decide(new PushPass.View(eye, pace, coming, scale > CombatLogic.STRONG ? 0 : ticksToFull(player, scale),
                    inReach(player, nearest), passWay >= 0));
            pushMoves.merge(move.name().toLowerCase(), 1, Integer::sum);
            air = null;
            leaping = false;
            noPathSince = -1;
            if (move == PushPass.Move.RUN) { runOff(player, pace); return true; }
            aim(player, nearest);
            if (move == PushPass.Move.STRIKE) { player.setSprinting(true); strike(player, nearest); }
            else if (move == PushPass.Move.MEET) { approach(player, nearest); sprint = true; }
            return true;
        }

        /** The ground round the body as {@link Kite} asks for it, shut where the fight's leash ends. */
        private Kite.Ground leashed(ServerPlayer player) {
            var ground = runs(player);
            int bx = (int) Math.floor(player.getX()), bz = (int) Math.floor(player.getZ());
            return (x, z, h) -> FightLogic.withinLeash(params.anchor(), params.leash(), bx + x + EscapeLogic.DX[h], player.getY(),
                    bz + z + EscapeLogic.DZ[h]) && ground.open(x, z, h);
        }

        /**
         * The leashed ground, shut where the run would leave a mob behind that fights hand to hand ({@link PushPass#keeps}).
         * With more than {@code heels} at its heels the body has no room to bend. A sword or axe strikes from three blocks:
         * with two there it was hit in 4 of 23 fights that did (traced). A spear keeps them farther off.
         */
        private Kite.Ground together(ServerPlayer player, int heels) {
            var ground = leashed(player);
            double px = player.getX(), pz = player.getZ();
            var pressing = near.stream().filter(e -> Profiles.presses(typeId(e)) && swings(e)).toList();
            var behind = pressing.stream().filter(e -> player.distanceTo(e) >= PushPass.BEHIND).toList();
            if (behind.isEmpty() || pressing.size() - behind.size() > heels) return ground;
            return (x, z, h) -> {
                double toX = px + x + EscapeLogic.DX[h], toZ = pz + z + EscapeLogic.DZ[h];
                for (var e : behind)
                    if (!PushPass.keeps(Math.hypot(e.getX() - px - x, e.getZ() - pz - z), Math.hypot(e.getX() - toX, e.getZ() - toZ),
                            Math.hypot(EscapeLogic.DX[h], EscapeLogic.DZ[h]))) return false;
                return ground.open(x, z, h);
            };
        }

        /** One step back from the crowd, facing it; with no way open the body stands. */
        private void backFrom(ServerPlayer player, java.util.List<double[]> mobs) {
            if (!player.onGround()) { if (crowdWay >= 0) forward = -1; return; }
            var steps = FightLogic.steps(geometry(player), player.getFoodData().getFoodLevel(), params.anchor(), params.leash());
            int[] room = new int[EscapeLogic.DX.length];
            for (int h = 0; h < room.length; h++) {
                if (stepCode(player, EscapeLogic.DX[h], EscapeLogic.DZ[h]) != 1) continue;
                room[h] = FightLogic.room(player.getX(), player.getY(), player.getZ(), EscapeLogic.DX[h], EscapeLogic.DZ[h],
                        CrowdLogic.ROOM, steps);
            }
            crowdWay = CrowdLogic.back(player.getX(), player.getZ(), mobs, room, crowdWay);
            if (crowdWay < 0) return;
            BodyBuild.aim(player, FightLogic.yaw(-EscapeLogic.DX[crowdWay], -EscapeLogic.DZ[crowdWay]), 0);
            forward = -1;
        }

        /** The carried sword with the most Sweeping Edge, or null with none: without it a sweep does 1 damage. */
        private static String sweeper(ServerPlayer player) {
            var sweeping = player.level().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                    .get(net.minecraft.world.item.enchantment.Enchantments.SWEEPING_EDGE).orElse(null);
            if (sweeping == null) return null;
            var inv = player.getInventory();
            String best = null;
            int most = 0;
            for (int i = 0; i < 36; i++) {
                var stack = inv.getItem(i);
                if (stack.isEmpty() || !stack.is(net.minecraft.tags.ItemTags.SWORDS)) continue;
                int level = EnchantmentHelper.getItemEnchantmentLevel(sweeping, stack);
                if (level > most) { most = level; best = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(); }
            }
            return best;
        }

        private static boolean shielded(ServerPlayer player) {
            return player.isUsingItem() && player.getUsedItemHand() == InteractionHand.OFF_HAND;
        }

        /** A shield the fight raised comes down before a technique that uses the main hand (a draw, a charge). */
        private void lowerShield(ServerPlayer player) { if (shielded(player)) player.stopUsingItem(); }

        /**
         * Whether some mob in the fight hits in melee and will be in reach before a raise blocks: archers,
         * spellcasters and creepers do not swing, and a ravager stunned or just done biting is the opening to
         * strike, not a threat.
         */
        private boolean meleeThreat(ServerPlayer player) {
            for (var e : near) {
                if (!swings(e) || e instanceof net.minecraft.world.entity.monster.Ravager r && r.getAttackTick() > 0) continue;
                // a swarm of vexes is always near: behind the shield for each scratch the body would never strike or walk
                if (e instanceof net.minecraft.world.entity.monster.Vex && !ShieldLogic.outweighs(blow(player, e), player.getHealth())) continue;
                if (bitesSoon(player, e)) return true;
            }
            return false;
        }

        /** The space between the two boxes; 0 when they touch. */
        private static double gap(ServerPlayer player, LivingEntity e) {
            var body = player.getBoundingBox();
            var box = e.getBoundingBox();
            double gx = Math.max(0, Math.max(box.minX - body.maxX, body.minX - box.maxX));
            double gy = Math.max(0, Math.max(box.minY - body.maxY, body.minY - box.maxY));
            double gz = Math.max(0, Math.max(box.minZ - body.maxZ, body.minZ - box.maxZ));
            return Math.sqrt(gx * gx + gy * gy + gz * gz);
        }

        private static boolean bitesSoon(ServerPlayer player, LivingEntity e) {
            double dx = player.getX() - e.getX(), dz = player.getZ() - e.getZ(), d = Math.hypot(dx, dz);
            Vec3 v = e.getDeltaMovement();
            double closing = d < 1e-6 ? 0 : (v.x * dx + v.z * dz) / d;
            return ShieldLogic.threatened(gap(player, e), closing);
        }

        /** Whether a mob hits with what it holds or its body: not one that shoots, casts or blows up, nor a stunned ravager. */
        private static boolean swings(LivingEntity e) {
            return !(e instanceof net.minecraft.world.entity.monster.RangedAttackMob
                    || e instanceof net.minecraft.world.entity.monster.illager.SpellcasterIllager
                    || e instanceof net.minecraft.world.entity.monster.Creeper
                    || e instanceof net.minecraft.world.entity.monster.Ravager r && r.getStunnedTick() > 0);
        }

        /**
         * Crit melee: jump so the strike on the way down lands where the target will be (CritForecast:
         * in place, backward from a mob walking in, walking or sprinting at one backing off), and step
         * on the ground until a hop will land. Round an obstacle or out of sight, it walks in as before.
         */
        private void melee(ServerPlayer player, LivingEntity target, String weapon) {
            holdWeapon(player, weapon);
            var biter = biting(player);
            aim(player, biter != null ? biter : target);
            boolean reach = inReach(player, target);
            outrun = biter == null && tactic.crit() && CombatLogic.kind(heldId(player)).crits()
                    && player.getFoodData().getFoodLevel() > EscapeLogic.SPRINT_FOOD
                    && CritForecast.outpaced(critScene(player, target, targetStep));
            guard(player, reach, biter != null);
            if (biter != null) {  // stand behind the shield, facing the bite; the strike comes in the opening after
                air = null;
                if (reach) noPathSince = -1;
                return;
            }
            if (chase != null && player.onGround() && (reach || straight(player, target))) chase = null;  // round it: the forecast's again
            if (tactic.crit() && CombatLogic.kind(heldId(player)).crits() && critHere(player) && chase == null
                    && player.hasLineOfSight(target)) {
                forecastMelee(player, target, reach);
                if (reach) noPathSince = -1;
                return;
            }
            air = null;
            var act = meleeAct(player, target, reach, tactic.crit(), tactic.sweep());
            switch (act) {
                case JUMP -> jump = true;
                case STRIKE -> { player.setSprinting(false); strike(player, target); }
                case SPRINT_STRIKE -> { player.setSprinting(true); strike(player, target); }
                case NONE -> { }
            }
            // sprint in: the strike itself drops the sprint when it wants the crit
            if (!reach) { approach(player, target); sprint = true; }
            else noPathSince = -1;
        }

        /** Whether the walk straight in on a target this near is open: a chase round something has done its work. */
        private boolean straight(ServerPlayer player, LivingEntity target) {
            if (flatTo(player, target) > STRAIGHT || !player.hasLineOfSight(target)) return false;
            double[] start = {Math.floor(player.getX()), Math.rint(player.getY() * 2) / 2, Math.floor(player.getZ())};
            return FightLogic.open(start, target.getX(), target.getY(), target.getZ(), 2 * STRAIGHT,
                    FightLogic.steps(geometry(player), player.getFoodData().getFoodLevel(),
                            params.anchor(), params.leash()));
        }

        /**
         * The strike falls on the way down of a hop the forecast picked. After it the body flies back out of the
         * target's reach, and backs off on the ground until the next hop has the weapon full: the cooldown of an
         * axe is long enough for a mob to walk in and hit.
         */
        private void forecastMelee(ServerPlayer player, LivingEntity target, boolean reach) {
            if (!player.onGround()) {
                if (reach && falling(player) && player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG) {
                    boolean threat = critScene(player, target, targetStep).mobReach() > 0;
                    player.setSprinting(false);
                    strike(player, target);
                    air = new Keys(CritForecast.recoil(air == null ? 0 : air.forward(), threat, roomBehind), false);
                } else if (ticks - fleeTick == 1) {
                    flee(player, target, "cooldown");
                    return;
                }
                if (air != null) { forward = air.forward(); sprint = air.sprint(); }
                else if (leaping) approach(player, target);
                else walk(player, target, 1);  // up a step it was walking onto
                return;
            }
            air = null;
            leaping = false;
            int in = stepCode(player, target.getX() - player.getX(), target.getZ() - player.getZ());
            int back = stepCode(player, player.getX() - target.getX(), player.getZ() - target.getZ());
            roomBehind = back == 1;
            boolean away = roomBehind || EscapeTask.look(player, geometry(player), around, -1).heading() >= 0;
            boolean run = player.getFoodData().getFoodLevel() > EscapeLogic.SPRINT_FOOD;
            var plan = CritForecast.plan(critScene(player, target, targetStep),
                    new CritForecast.Ways(SafeHop.hops(geometry(player), pose(player), target.getX() - player.getX(),
                            target.getZ() - player.getZ(), in == 1, roomBehind), in != 0, roomBehind, away, run));
            if (plan.hop() != null) {
                air = new Keys(plan.hop().forward, plan.hop().sprint);
                jump = true; forward = air.forward(); sprint = air.sprint();
                return;
            }
            switch (plan.step()) {
                case APPROACH -> { approach(player, target); sprint = true; }
                case RETREAT -> {  // backward while that is level, else turn and run round the step or the wall
                    if (!roomBehind || outrun) { flee(player, target, "cooldown"); return; }
                    walk(player, target, -1);
                    air = new Keys(-1, false);  // off a ledge, or knocked up
                }
                case STRIKE -> {  // upon the body with no crit landing safely: a sprint hit knocks it back
                    if (reach && player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG) {
                        player.setSprinting(true);
                        strike(player, target);
                    }
                }
                case HOLD -> { }
            }
        }

        /** A flee's start, the evidence of why it fled: tick, cause, gaps, and a creeper's swell state. */
        private Map<String, Object> fleeStart(ServerPlayer player, LivingEntity target, String cause) {
            var out = new LinkedHashMap<String, Object>();
            out.put("tick", ticks);
            out.put("cause", cause);
            out.put("distance", round1(Math.sqrt(player.distanceToSqr(target))));
            out.put("eye", round1(Math.sqrt(target.getBoundingBox().distanceToSqr(player.getEyePosition()))));
            if (target instanceof net.minecraft.world.entity.monster.Creeper c) {
                out.put("swell_dir", c.getSwellDir());
                out.put("swelling", Math.round(c.getSwelling(0) * 100) / 100.0);
                out.put("ignited", c.isIgnited());
            }
            return out;
        }

        private static boolean swelling(LivingEntity target) {
            return target instanceof net.minecraft.world.entity.monster.Creeper c && CombatLogic.lit(c.getSwellDir(), c.getSwelling(0));
        }

        /** Any swell left: hit-and-back walks back inside the fuse, so it waits for the swell to drain fully. */
        private static boolean swollen(LivingEntity target) {
            return target instanceof net.minecraft.world.entity.monster.Creeper c
                    && (c.getSwellDir() > 0 || c.getSwelling(0) > 0);
        }

        /**
         * Face away and sprint as the escape op does: each grounded tick the safe heading with the least
         * pressure from every mob around (EscapeTask.steer), jumping where a sprint-jump lands level, so a
         * blocked straight line is stepped round instead of stood in. Walking backwards is too slow to
         * outrun a swell. Cornered (no safe heading): it holds.
         */
        private void flee(ServerPlayer player, LivingEntity target, String cause) {
            if (ticks - fleeTick > 1) {  // a new flee: its heading is picked afresh, and its start recorded
                flees++;
                fleeHeading = -1;
                if (fleeLog.size() < FLEE_LOG) fleeLog.add(fleeStart(player, target, cause));
            }
            fleeTick = ticks;
            if (!player.onGround()) {  // mid-jump: hold the heading taken off on
                if (fleeHeading < 0) return;
                forward = 1;
                sprint = true;
                BodyBuild.aim(player, FightLogic.yaw(EscapeLogic.DX[fleeHeading], EscapeLogic.DZ[fleeHeading]), 0);
                return;
            }
            var steer = EscapeTask.steer(player, geometry(player), around, fleeHeading);
            fleeHeading = steer.heading();
            if (fleeHeading < 0) return;
            forward = 1;
            sprint = steer.sprint();
            jump = steer.jump();
        }

        /**
         * Runs out of a damaging cloud (dragon's breath) before anything else is done in the fight. With no
         * safe way out it fights on: standing idle in the cloud only costs health.
         */
        private boolean leaveCloud(ServerPlayer player) {
            boolean leaving = ticks - cloudTick <= 1;
            if (!leaving) cloudHeading = -1;
            var clouds = CloudLogic.leaving(player.getX(), player.getY(), player.getZ(), BodyClouds.harmful(player), leaving);
            if (clouds.isEmpty()) return false;
            if (!player.onGround()) {  // mid-jump: hold the heading taken off on
                if (cloudHeading < 0) return false;
                BodyBuild.aim(player, FightLogic.yaw(EscapeLogic.DX[cloudHeading], EscapeLogic.DZ[cloudHeading]), 0);
                sprint = true;
            } else {
                var steer = EscapeTask.turn(player, EscapeTask.out(player, geometry(player), clouds, cloudHeading));
                cloudHeading = steer.heading();
                if (cloudHeading < 0) return false;
                sprint = steer.sprint();
                jump = steer.jump();
            }
            cloudTick = ticks;
            stopDraw(player);
            forward = 1;
            return true;
        }

        /**
         * Spear: hold the band just past the target's reach and jab at full charge. The band is
         * judged a few ticks ahead at the gap's closing speed (CombatLogic.poke), so the body backs off
         * before a target walking in is inside it. A creeper's band (FUSE_KEEP) keeps it from lighting;
         * one that lights anyway is outrun first. A back step that is blocked is stepped round (flee).
         */
        private void poke(ServerPlayer player, LivingEntity target) {
            poke(player, target, params.weapon(), tactic.keepMin(), tactic.keepMax());
        }

        /** The jab held in keepMin..keepMax (eye to box) with the given spear; the lance's close technique too. */
        private void poke(ServerPlayer player, LivingEntity target, String weapon, double keepMin, double keepMax) {
            holdWeapon(player, weapon);
            int lunge = lungeLevel(player, player.getMainHandItem());
            boolean pushes = LungeLogic.fires(lunge, player.getFoodData().getFoodLevel(), player.isInWater(),
                    player.isFallFlying(), player.isPassenger());
            if (pushes && target instanceof net.minecraft.world.entity.monster.Creeper) {  // the push must not end inside the fuse: hold the band out past the carry
                var band = LungeLogic.band(lunge, keepMin, keepMax);
                keepMin = band[0]; keepMax = band[1];
            }
            double eye = Math.sqrt(target.getBoundingBox().distanceToSqr(player.getEyePosition()));
            double closing = Double.isNaN(lastEye) ? 0 : lastEye - eye;
            lastEye = eye;
            var move = CombatLogic.poke(eye, closing, Math.sqrt(player.distanceToSqr(target)), keepMin,
                    keepMax, swelling(target), retreating);
            retreating = move == CombatLogic.Move.FLEE;
            if (retreating) { flee(player, target, "swell"); return; }
            aim(player, target);
            if (move == CombatLogic.Move.APPROACH) approach(player, target);
            else if (move == CombatLogic.Move.RETREAT) {
                walk(player, target, -1);
                if (forward == 0) { flee(player, target, "blocked"); return; }  // the back step is blocked: round it
            }
            if (move != CombatLogic.Move.APPROACH) noPathSince = -1;  // in its band: reached
            var stack = player.getMainHandItem();
            var spear = stack.get(DataComponents.PIERCING_WEAPON);
            // the item's own minimum charge, and full charge for full damage (the jab resets it)
            boolean charged = !player.cannotAttackWithItem(stack, 5) && player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG;
            if (spear != null && player.hasLineOfSight(target) && CombatLogic.jabReach(eye) && charged) {
                boolean creeper = target instanceof net.minecraft.world.entity.monster.Creeper;
                var view = new LungeLogic.View(eye, lunge, player.getFoodData().getFoodLevel(), player.isInWater(),
                        player.isFallFlying(), player.isPassenger(), creeper);
                if (!LungeLogic.jab(view)) { lungesHeld++; return; }  // its push would carry the body through
                float before = target.getHealth();
                spear.attack(player, net.minecraft.world.entity.EquipmentSlot.MAINHAND);  // the server's STAB path
                if (pushes) lunges++;
                if (target.getHealth() < before || !target.isAlive()) hits++;
            }
        }

        /** The Lunge level of the spear in hand: 0 for none. */
        private static int lungeLevel(ServerPlayer player, ItemStack stack) {
            if (stack == null || stack.isEmpty()) return 0;
            return player.level().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                    .get(net.minecraft.world.item.enchantment.Enchantments.LUNGE)
                    .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, stack)).orElse(0);
        }

        /** The carried spear the lance charges with: the requested one, else any; null when none is carried. */
        private ItemStack spearStack(ServerPlayer player) {
            var inv = player.getInventory();
            ItemStack any = null;
            for (int i = 0; i < 36; i++) {
                var stack = inv.getItem(i);
                if (stack.isEmpty() || stack.get(DataComponents.KINETIC_WEAPON) == null) continue;
                String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                if (id.equals(params.weapon())) return stack;
                if (any == null) any = stack;
            }
            return any;
        }

        /**
         * Spear charge (LanceLogic): hold the use and sprint at the target so its box crosses the look 2.3 to
         * 4.2 from the eye on a fast tick, sprint-jumping when the ground run is too slow for it (a skeleton
         * backing off). Inside the charge's reach the melee weapon, when carried, takes over until the target
         * is far out again; a lone spear jabs there instead of backing off for a run-up; a creeper is outrun
         * after each hit. Without a spear it is the melee fight.
         */
        private void lance(ServerPlayer player, LivingEntity target, double distance) {
            var stack = spearStack(player);
            var kinetic = stack == null ? null : stack.get(DataComponents.KINETIC_WEAPON);
            if (kinetic == null) { lanceMelee = false; melee(player, target, tactic.melee()); return; }
            String spear = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            boolean creeper = target instanceof net.minecraft.world.entity.monster.Creeper;
            double eye = Math.sqrt(target.getBoundingBox().distanceToSqr(player.getEyePosition()));
            double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), across = Math.hypot(dx, dz);
            double ux = across > 1e-6 ? dx / across : 0, uz = across > 1e-6 ? dz / across : 0;
            var velocity = player.getDeltaMovement();
            double bodyV = velocity.x * ux + velocity.z * uz;
            double closing = targetStep == null ? 0 : -(targetStep[0] * ux + targetStep[1] * uz);
            boolean using = player.isUsingItem() && player.getUseItem().get(DataComponents.KINETIC_WEAPON) != null;
            if (tactic.melee() != null && !creeper && LungeLogic.fires(lungeLevel(player, stack), player.getFoodData().getFoodLevel(),
                    player.isInWater(), player.isFallFlying(), player.isPassenger())) {
                if (using) player.stopUsingItem();
                lungeIn(player, target, spear, eye);
                return;
            }
            boolean hit = using && dealtNow > 0;
            if (hit) {
                hits++;
                if (chargeLog.size() < FLEE_LOG) {
                    var known = player.getKnownMovement();
                    chargeLog.add(new LinkedHashMap<>(Map.of("tick", ticks, "eye", round1(eye),
                            "dealt", round1(dealtNow), "speed", round1(Math.hypot(known.x, known.z) * 20),
                            "after", lastLance == null ? "none" : lastLance.name().toLowerCase())));
                }
            }
            int window = kinetic.damageConditions().map(KineticWeapon.Condition::maxDurationTicks).orElse(0);
            var act = LanceLogic.decide(new LanceLogic.View(eye, distance, bodyV, closing, player.onGround(), using,
                    using ? player.getTicksUsingItem() : 0, kinetic.delayTicks(), window, tactic.melee() != null,
                    creeper, swelling(target), swollen(target), retreating, lanceMelee, hit));
            retreating = act.fleeing();
            lanceMelee = act.inMelee();
            lanceMoves.merge(act.move().name().toLowerCase(), 1, Integer::sum);
            lastLance = act.move();
            if (act.move() == LanceLogic.Move.MELEE || act.move() == LanceLogic.Move.JAB) {
                if (using) player.stopUsingItem();
                if (act.move() == LanceLogic.Move.JAB) {
                    lowerShield(player);
                    poke(player, target, spear, LanceLogic.JAB_KEEP_MIN, LanceLogic.JAB_KEEP_MAX);
                }
                else melee(player, target, tactic.melee());
                return;
            }
            lowerShield(player);
            air = null;
            holdWeapon(player, spear);
            switch (act.use()) {
                case START -> useHeld(player);
                case RESTART -> { player.stopUsingItem(); useHeld(player); }
                case STOP -> player.stopUsingItem();
                case KEEP -> { }
            }
            if (act.move() == LanceLogic.Move.FLEE) { flee(player, target, hit ? "after_hit" : "swell"); return; }
            aimLevel(player, target);
            switch (act.move()) {
                case CHARGE -> { approach(player, target); sprint = true; }
                case BURST -> {
                    if (stepCode(player, dx, dz) != 0) { jump = true; forward = 1; sprint = true; }
                    else { approach(player, target); sprint = true; }  // the way ahead is blocked: round it
                }
                case BACK -> {
                    walk(player, target, -1);
                    if (forward == 0) { flee(player, target, "blocked"); return; }
                }
                case HOLD, FLEE, MELEE, JAB -> { }
            }
            if (eye <= LanceLogic.FAR + 1) noPathSince = -1;
        }

        /**
         * A Lunge spear with a swing weapon carried (LungeLogic.open): run in with the spear, jab from past a sword's reach
         * so the push ends beside the target, and fight on with the swing weapon.
         */
        private void lungeIn(ServerPlayer player, LivingEntity target, String spear, double eye) {
            var held = player.getMainHandItem();
            boolean charged = BuiltInRegistries.ITEM.getKey(held.getItem()).toString().equals(spear)
                    && !player.cannotAttackWithItem(held, 5) && player.getAttackStrengthScale(0.5f) > CombatLogic.STRONG;
            var open = LungeLogic.open(eye, lanceMelee, charged, player.hasLineOfSight(target));
            lanceMelee = open != LungeLogic.Open.CLOSE;
            lanceMoves.merge("lunge_" + open.name().toLowerCase(), 1, Integer::sum);
            if (open == LungeLogic.Open.MELEE) { melee(player, target, tactic.melee()); return; }
            lowerShield(player);
            air = null;
            if (open == LungeLogic.Open.JAB) { poke(player, target, spear, LanceLogic.JAB_KEEP_MIN, LanceLogic.JAB_KEEP_MAX); return; }
            holdWeapon(player, spear);
            aim(player, target);
            approach(player, target);
            sprint = true;
            if (eye <= LanceLogic.FAR + 1) noPathSince = -1;
        }

        private static void useHeld(ServerPlayer player) {
            player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
        }

        /**
         * The charge hits along the look, and its speed is the move along it: look level (at the target's
         * box where the eye's height crosses it), so the run is not spent climbing the look. An enderman's
         * legs, never its eyes.
         */
        private void aimLevel(ServerPlayer player, LivingEntity target) {
            if (tactic.noGaze()) { aim(player, target); return; }
            var box = target.getBoundingBox();
            Vec3 eye = player.getEyePosition();
            double y = Math.clamp(eye.y, box.minY + .2, Math.max(box.minY + .2, box.maxY - .2));
            BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(target.getX() - eye.x), target.getZ() - eye.z)),
                    PlacementLogic.pitchTo(target.getX() - eye.x, y - eye.y, target.getZ() - eye.z));
        }

        /** Creeper: a sprint hit knocks it back, then keep off until its swell is gone. */
        private void hitAndBack(ServerPlayer player, LivingEntity target, double distance) {
            holdWeapon(player, params.weapon());
            boolean reach = inReach(player, target);
            guard(player, reach, false);
            var others = new java.util.ArrayList<CombatLogic.Fuse>();
            for (LivingEntity e : near)
                if (e != target && e instanceof net.minecraft.world.entity.monster.Creeper)
                    others.add(new CombatLogic.Fuse(Math.sqrt(player.distanceToSqr(e)), swollen(e)));
            var fuse = CombatLogic.fuse(new CombatLogic.Fuse(distance, swollen(target)), others);
            String plan = CombatLogic.hitAndBack(retreating, fuse.distance(), fuse.swelling(), reach, player.getAttackStrengthScale(0.5f));
            switch (plan) {
                case "strike" -> { aim(player, target); player.setSprinting(true); strike(player, target); retreating = true; }
                case "retreat" -> flee(player, target, "after_hit");
                default -> {
                    retreating = false; aim(player, target); approach(player, target); sprint = true;
                    if (reach) noPathSince = -1;
                }
            }
        }

        /**
         * Trident (Loyalty): the bow's band, a 10-tick draw, a throw with drop and lead at 2.5 a tick. While it is
         * out (in flight, coming back), a target that closes in meets the backup weapon and the band is kept
         * otherwise. One without Loyalty is never thrown (it would not come back): it is swung.
         */
        private void throwTrident(ServerPlayer player, LivingEntity target, double distance) {
            String trident = params.weapon();
            ItemStack held = carried(player, trident);
            boolean close = distance < CombatLogic.SNIPE_CLOSE;
            if (held != null && tridentOut) { tridentOut = false; tridentReturns++; }
            if (held != null && EnchantmentHelper.getTridentReturnToOwnerAcceleration(
                    (net.minecraft.server.level.ServerLevel) player.level(), held, player) <= 0) {
                stopDraw(player);
                melee(player, target, trident);
                return;
            }
            if (held == null || close) {  // out and coming back, or upon the body: swing what there is
                stopDraw(player);
                String swing = tactic.melee() != null ? tactic.melee() : held != null ? trident : null;
                if (close && swing != null) { melee(player, target, swing); return; }
                aim(player, target);
                var move = CombatLogic.keep(distance, tactic.keepMin(), tactic.keepMax());
                if (move == CombatLogic.Move.APPROACH) walk(player, target, 1);
                else if (move == CombatLogic.Move.RETREAT) walk(player, target, -1);
                if (player.hasLineOfSight(target)) noPathSince = -1;
                return;
            }
            lowerShield(player);
            if (shoot(player, target, distance, CombatLogic.TRIDENT_DRAW, CombatLogic.TRIDENT_SPEED)) { tridentThrows++; tridentOut = true; }
        }

        /** One tick at an end crystal: bow only, since it blows up when it breaks. Its end is the fight's end. */
        private String shootCrystal(ServerPlayer player) {
            if (!crystal.isAlive()) {
                kills.died(crystal.getUUID().toString(), typeId(crystal));
                diedAt = java.util.List.of(crystal.getX(), crystal.getY(), crystal.getZ());
                stopDraw(player);
                return "done";
            }
            double distance = Math.sqrt(player.distanceToSqr(crystal));
            closest = Math.min(closest, distance);
            lowerShield(player);
            holdWeapon(player, params.weapon());
            forward = 0; sprint = false;
            double[] shot = crystalShot(player);
            if (shot != null) { noShotSince = -1; BodyBuild.aim(player, (float) shot[0], (float) shot[1]); }
            else {
                if (noShotSince < 0) noShotSince = ticks;
                if (CombatLogic.shotBlocked(noShotSince, ticks)) { stopDraw(player); return "unreachable"; }
                aim(player, crystal);
            }
            draw(player, CombatLogic.FULL_DRAW, shot != null, shot != null);
            return null;
        }

        /** The aim whose arc reaches the crystal past the pillar's rim, the middle first, then higher and to the sides. */
        private double[] crystalShot(ServerPlayer player) {
            Vec3 from = player.getEyePosition().subtract(0, .1, 0), feet = crystal.position().subtract(from);
            var points = new java.util.ArrayList<double[]>();
            for (double y : new double[]{1, 1.5, 1.9})
                for (double[] side : new double[][]{{0, 0}, {-.7, 0}, {.7, 0}, {0, -.7}, {0, .7}})
                    points.add(new double[]{feet.x + side[0], feet.y + y, feet.z + side[1]});
            return CombatLogic.clearShot(points, CombatLogic.ARROW_SPEED, (ax, ay, az, bx, by, bz) ->
                    player.level().clip(new ClipContext(from.add(ax, ay, az), from.add(bx, by, bz), ClipContext.Block.COLLIDER,
                            ClipContext.Fluid.NONE, player)).getType() == net.minecraft.world.phys.HitResult.Type.MISS);
        }

        /** Bow: keep the band, draw 20 ticks, aim with drop and lead, release. */
        /** The last tick a ghast was in sight. */
        private int ghastSeen;

        /** Stands in the ghast's sight and looks at it: {@link Fireballs} sends back what it shoots. False once it has been out of sight too long. */
        private boolean standForFireballs(ServerPlayer player, LivingEntity target) {
            stopDraw(player);
            lowerShield(player);
            if (params.weapon() != null) holdWeapon(player, params.weapon());
            aim(player, target);
            if (ghastSeen == 0 || player.hasLineOfSight(target)) ghastSeen = ticks;
            return ticks - ghastSeen <= DeflectLogic.OUT_OF_SIGHT_TICKS;
        }

        private void snipe(ServerPlayer player, Entity target, double distance) {
            shoot(player, target, distance, CombatLogic.FULL_DRAW, CombatLogic.ARROW_SPEED);
        }

        /** The held projectile weapon (a bow, a trident): keep the band, draw `fullDraw`, aim at `speed`, release. */
        private boolean shoot(ServerPlayer player, Entity target, double distance, int fullDraw, double speed) {
            holdWeapon(player, params.weapon());
            var move = CombatLogic.keep(distance, tactic.keepMin(), tactic.keepMax());
            boolean sight = player.hasLineOfSight(target);
            Vec3 from = player.getEyePosition().subtract(0, .1, 0), at = target.getBoundingBox().getCenter();
            Vec3 v = target.getDeltaMovement();
            double[] shot = CombatLogic.aim(at.x - from.x, at.y - from.y, at.z - from.z, v.x, v.y, v.z, speed);
            if (shot != null) BodyBuild.aim(player, (float) shot[0], (float) shot[1]);
            else aim(player, target);
            // out of sight: walk round what hides it (no shot is released without sight, so the
            // chase may turn the body); in sight, step with the aim kept on the shot
            // a boss that flies comes back by itself: the body keeps its place, for under it may be the void
            if (BossPlan.standsGround(typeId(target))) { forward = 0; sprint = false; }
            else if (!sight) approach(player, target);
            else if (move == CombatLogic.Move.APPROACH || shot == null) walk(player, target, 1);
            else if (move == CombatLogic.Move.RETREAT) walk(player, target, -1);
            if (sight) noPathSince = -1;
            return draw(player, fullDraw, sight, shot != null);
        }

        /** One tick of the draw: start, hold or release it; true when it released. */
        private boolean draw(ServerPlayer player, int fullDraw, boolean sight, boolean inRange) {
            boolean released = false;
            // The draw is an item use run here, as a client sends use-item when no entity is in its reach;
            // through the click helper, its entity-reach guard cancelled the draw whenever a mob stood 3 to
            // 4.5 blocks along the aim (CombatLogic.draw).
            switch (CombatLogic.draw(player.isUsingItem(), player.getTicksUsingItem(), fullDraw, sight, inRange)) {
                case START -> player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
                case RELEASE -> { player.releaseUsingItem(); shots++; released = true; }
                case HOLD, NONE -> { }
            }
            return released;
        }

        /** Ends a draw without loosing the arrow (the fight turns to its melee weapon). */
        private void stopDraw(ServerPlayer player) {
            if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND) player.stopUsingItem();
        }

        private void strike(ServerPlayer player, LivingEntity target) {
            braced = 0;
            if (BodyEntity.strike(player, target)) crits++;
            hits++;
            struck = target.getUUID();
        }

        // -- smash: the mace on the way down from a wind-charge launch (rules in WindLogic and SmashLogic;
        //    docs/design/COMBAT_ABILITIES_2026-12-18.md 3.2). A player never walks to a ledge for it: the launch is its own.

        /** Where the smash is: walking to the target, launching, falling on it, or over (the melee weapon's fight). */
        private enum Smash { CLOSE_IN, LAUNCH, AIR, FLY, OVER }

        private Smash smashing = Smash.CLOSE_IN;
        /** The elytra dive or Riptide rise under way (its own task, stepped here), null when none is. */
        private Task flying;
        private AirStrike flyStrike;
        /** The foe the flight goes for: held for the whole flight, which no pick can see from up there. */
        private LivingEntity flyTarget;
        /** How each flight ended and what its blow did, for the result's fly_log. */
        private final java.util.List<Map<String, Object>> flyLog = new java.util.ArrayList<>();
        /** Ticks spent in the phase; the loud caps' counter. */
        private int phaseTicks;
        /** The launch under way (null: none yet), and whether its fall has struck. */
        private WindLogic.Launch launch;
        /** The height the body stood at when it launched, until it is down again (null: on its own feet). */
        private Double launchedFrom;
        /** The first FLEE_LOG launches of the fight, for the result's smash_log; the last one is watched until it is over. */
        private final java.util.List<SmashFlight> flights = new java.util.ArrayList<>();
        private SmashFlight flight;
        private boolean launchStruck;
        /** The tick of the fight the last mace blow of the wind smash fell on. */
        private int blowTick;
        /** The line from the body to the target at the launch, which the body looks along while it throws. */
        private double lineX = 1, lineZ;
        /** Why the smash was given up and the fight went on in melee (null: not given up), for the result. */
        private String smashGivenUp;
        /** The log's row of a smash given up before its launch (null: none was). */
        private Map<String, Object> neverLaunched;
        /** The step up the body is hopping onto, null on the flat. */
        private FightLogic.Climb climb;
        /** Smash evidence: swings that smashed, the damage they dealt, and launches begun. */
        private int smashes, launches, dives, riptides;
        private double smashDamage;

        /** Given up before a launch: the log says how far the target stood, which tells a late launch from a mob met too near. */
        private void refuseSmash(String reason, double gap) {
            neverLaunched = SmashFlight.refused(ticks, reason, gap);
            giveUpSmash(reason);
        }

        private void giveUpSmash(String reason) {
            if (smashGivenUp == null) smashGivenUp = reason;
            smashing = Smash.OVER;
            chase = null;
            noPathSince = -1;
        }

        /**
         * Mace smash: walk to within a few blocks of the target holding the mace, look straight down, launch off a
         * wind charge at its own feet, drift toward the target on the way down and swing on the last airborne
         * tick; on the ground again it is the melee weapon's fight. Anything the smash cannot do (no mace, no charge, a
         * launch that will not go, no room to rise, a drop below the launch that would leave the body under the health
         * floor, a blow that missed) is said loudly in the result and left to the plain fight, never retried in a loop.
         */
        private void smash(ServerPlayer player, LivingEntity target) {
            if (flight != null) flight.seen(ticks, player.getY(), flatTo(player, target), player.getY() - target.getY(), player.getHealth());
            switch (smashing) {
                case CLOSE_IN -> closeIn(player, target);
                case LAUNCH -> launch(player, target);
                case AIR -> fall(player, target);
                case FLY -> fly(player, target);
                case OVER -> melee(player, target, tactic.melee());
            }
            if (smashing == Smash.OVER) { flight = null; launchedFrom = null; }
        }

        /** How the target goes, along the line from the body to it. */
        private WindLogic.Course course(double dx, double dz, double flat) {
            if (flat < 1e-6 || targetStep == null) return WindLogic.Course.STANDS;
            return new WindLogic.Course((runX * dx + runZ * dz) / flat, (runX * dz - runZ * dx) / flat, fleeing,
                    Math.hypot(targetStep[0] - runX, targetStep[1] - runZ) <= WindLogic.STEADY);
        }

        /** Ticks run on from the choice of a launch in the run to its jump. */
        private static final double RUN_ON = 3;
        /** Ticks the smash was held back by the target's raised shield, for the result. */
        private int shieldTicks;

        /** Whether the target holds its shield up at the body ({@link ShieldLogic#stops}). */
        private static boolean shieldStops(ServerPlayer player, LivingEntity target) {
            boolean raised = target.isUsingItem() && target.getUseItem().has(DataComponents.BLOCKS_ATTACKS);
            double yaw = Math.toRadians(target.getYHeadRot());
            return ShieldLogic.stops(raised, -Math.sin(yaw), Math.cos(yaw), player.getX() - target.getX(), player.getZ() - target.getZ());
        }

        /** The axe carried that takes a shield down, or null. */
        private static String axe(ServerPlayer player) {
            var inv = player.getInventory();
            for (int i = 0; i < 36; i++)
                if (inv.getItem(i).is(ItemTags.AXES)) return BuiltInRegistries.ITEM.getKey(inv.getItem(i).getItem()).toString();
            return null;
        }

        private static double flatTo(ServerPlayer player, LivingEntity target) {
            return Math.hypot(target.getX() - player.getX(), target.getZ() - player.getZ());
        }

        /**
         * Get the target to within the launch gap on foot; the mace and a charge are checked first. The melee weapon is
         * in hand for the walk, not the mace: a weapon just taken has no charge, and a mob that gets here first must meet
         * one that does. The mace comes out in the air, where there is time for it.
         */
        private void closeIn(ServerPlayer player, LivingEntity target) {
            var lift = Lift.valueOf(tactic.lift().toUpperCase(Locale.ROOT));
            if (!lift.wind()) { takeFlight(player, target, lift); return; }
            String axe = shieldStops(player, target) ? axe(player) : null;
            // the axe that takes a shield down stays in hand: every change of weapon empties its charge
            if (axe == null) holdWeapon(player, tactic.melee() != null ? tactic.melee() : params.weapon());
            double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.hypot(dx, dz);
            String lacking = carried(player, WindLogic.CHARGE) == null ? "no_charge"
                    : CombatLogic.kind(params.weapon()) != CombatLogic.Kind.MACE || carried(player, params.weapon()) == null ? "no_mace"
                    : ++phaseTicks > WindLogic.CLOSE_IN_WALK ? "launch_late" : null;
            if (lacking != null) { refuseSmash(lacking, flat); melee(player, target, tactic.melee()); return; }
            if (shieldStops(player, target)) {
                // the blow would be thrown away on it: the shield is fought down first, with an axe if there is one
                shieldTicks++;
                melee(player, target, axe != null ? axe : tactic.melee());
                return;
            }
            boolean swings = swings(target);
            double reach = swings ? reachOf(target, dx, dz, flat) : 0, closing = swings ? closingOf(player, target, dx, dz, flat) : 0;
            var motion = player.getDeltaMovement();
            var ground = ground(player);
            if (swings && WindLogic.pressed(flat, reach, closing, flat > 1e-6 ? (motion.x * dx + motion.z * dz) / flat : 0, ground)) {
                // in the body's face it is fought there; only a mace alone still knocks it back for the room to launch
                if (tactic.melee() != null && CombatLogic.kind(tactic.melee()) != CombatLogic.Kind.MACE) refuseSmash("pressed", flat);
                melee(player, target, tactic.melee());
                return;
            }
            var go = player.onGround() ? WindLogic.go(flat, reach, closing, stepsUp(player, dx, dz), ground) : WindLogic.Go.STEP;
            double speed = motion.horizontalDistance(), slide = speed > 1e-6 ? ground.stop(speed).distance() / speed : 0;
            // the ordered launch was priced where the fight began: the ceiling here may be lower, and the target may run
            var course = course(dx, dz, flat);
            boolean runner = course.runs();
            var method = go != WindLogic.Go.LAUNCH && !(runner && player.onGround() && go == WindLogic.Go.STEP) ? null : WindLogic.lead(WindLift.Method.of(lift), flat, target.getBbWidth() / 2,
                    flat > 1e-6 ? (motion.x * dx + motion.z * dz) / flat : 0, course, ground,
                    rise -> player.level().noCollision(player, player.getBoundingBox().expandTowards(0, rise, 0)),
                    EscapeLogic.sprint(player.getFoodData().getFoodLevel()));
            if (runner) go = method != null ? WindLogic.Go.LAUNCH : go == WindLogic.Go.LAUNCH ? WindLogic.Go.STEP : go;  // one that would come down behind it: run on
            if (method == WindLift.Method.SPRINT_JUMP) slide = RUN_ON;
            if (go == WindLogic.Go.LAUNCH && !footing(player, motion.x * slide, motion.z * slide)) {
                // it would slide onto a ledge's lip: stop short of it while there is ground under the body, else step off
                if (footing(player, 0, 0)) { forward = -1; return; }
                go = WindLogic.Go.STEP;
            }
            if (go != WindLogic.Go.LAUNCH) {
                aim(player, target);
                if (go == WindLogic.Go.STEP) {
                    leapFrom = runner ? 0 : LEAP_FROM;
                    approach(player, target);
                    leapFrom = LEAP_FROM;
                    if (runner && forward > 0) sprint = true;
                }
                return;
            }
            String refused = method == null ? "no_room"
                    : FightLogic.unsurvivable(FightLogic.missDrop(player.getY(), target.getY()), LiveSense.fallBody(player))
                    ? FightLogic.UNSURVIVABLE : null;
            if (refused != null) {
                refuseSmash(refused, flat);
                melee(player, target, tactic.melee());
                return;
            }
            if (flat > 1e-6) { lineX = dx / flat; lineZ = dz / flat; }
            smashing = Smash.LAUNCH;
            phaseTicks = 0;
            launch = new WindLogic.Launch(method);
            launchStruck = false;
            launchedFrom = player.getY();
            launches++;
            flight = new SmashFlight(ticks, method, flat, player.getY(), player.getHealth());
            if (flights.size() < FLEE_LOG) flights.add(flight);
            launch(player, target);
        }

        /**
         * The dive and the Riptide lifts need no walk to a gap: the body rises where it stands (the elytra's rocket, or the water
         * it is in) and comes down on the target, which a dive follows. The mace blow and the water bucket for a miss are the
         * flight's own ({@link AirStrike}); anything it cannot do is said loudly and left to the plain fight.
         */
        private void takeFlight(ServerPlayer player, LivingEntity target, Lift lift) {
            double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.hypot(dx, dz);
            if (flat > 1e-6) { lineX = dx / flat; lineZ = dz / flat; }
            if (lift == Lift.RIPTIDE && flat > com.vulpine.mcb.core.combat.Weapons.RIPTIDE_GAP) {
                // the rise goes straight up: from here it would come down nowhere near the target
                refuseSmash("too_far", flat);
                melee(player, target, tactic.melee());
                return;
            }
            try {
                flying = lift == Lift.DIVE ? DiveTask.fight(player, target, lineX, lineZ) : RiptideTask.fight(player, target, lineX, lineZ);
            } catch (BodyActions.Fail why) {
                refuseSmash(why.getMessage(), flat);
                melee(player, target, tactic.melee());
                return;
            }
            flyStrike = flying instanceof DiveTask dive ? dive.strike() : ((RiptideTask) flying).strike();
            flyTarget = target;
            smashing = Smash.FLY;
            phaseTicks = 0;
            launchStruck = false;
            launchedFrom = player.getY();  // the foe is looked for from the ground height, not from 40 blocks up
            launches++;
            if (flying instanceof DiveTask) dives++; else riptides++;
            fly(player, target);
        }

        /** One tick of the flight; when it is over the melee weapon is in hand again and the fight goes on. */
        private void fly(ServerPlayer player, LivingEntity target) {
            String ended = flying.step(player);
            if (ended == null) return;
            if (flyLog.size() < FLEE_LOG && flyStrike != null) {
                var row = new LinkedHashMap<String, Object>();
                row.put("ended", ended);
                flyStrike.report(row);
                flyLog.add(row);
            }
            boolean struck = flyStrike != null && flyStrike.struck();
            if (struck) { smashes++; smashDamage += flyStrike.dealt(); launchStruck = true; }
            try { DiveTask.takeOff(player); } catch (BodyActions.Fail ignored) { /* nowhere to put it: the flight has said why */ }
            flying = null;
            flyStrike = null;
            flyTarget = null;
            if (!"done".equals(ended) || !struck) giveUpSmash("done".equals(ended) ? "missed" : ended);
            else smashing = Smash.OVER;
            if (!player.onGround()) air = new Keys(-1, false);
            melee(player, target, tactic.melee());
        }

        /** The ground under the body: ice has less grip than the rest. */
        private static Ground ground(ServerPlayer player) {
            return new Ground(player.level().getBlockState(player.getBlockPosBelowThatAffectsMyMovement()).getBlock().getFriction());
        }

        /** The flat gap the target hits the body within, along the line between them. */
        private static double reachOf(LivingEntity target, double dx, double dz, double flat) {
            return CritForecast.mobReach(target.getBbWidth() / 2, flat > 1e-6 ? dx / flat : 1, flat > 1e-6 ? dz / flat : 0);
        }

        /** Blocks a tick the target walks in at along the line between them (negative: it backs off). */
        private double closingOf(ServerPlayer player, LivingEntity target, double dx, double dz, double flat) {
            boolean chasing = target instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() == player;
            double seen = targetStep == null || flat < 1e-6 ? 0 : (targetStep[0] * dx + targetStep[1] * dz) / flat;
            double speed = target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            return -CritForecast.intent(chasing, false, flat, seen, speed);
        }

        /** Look straight down, throw the charge at the feet and jump if the launch does (WindLogic); the fall begins once it has lifted the body. */
        private void launch(ServerPlayer player, LivingEntity target) {
            if (launch.away(player.onGround())) {
                smashing = Smash.AIR;
                phaseTicks = 0;
                fall(player, target);
                return;
            }
            var charge = carried(player, WindLogic.CHARGE);
            boolean noCharge = charge == null && !launch.thrown();
            if (noCharge || ++phaseTicks > WindLogic.LAUNCH_WAIT) {
                giveUpSmash(noCharge ? "no_charge" : "launch_late");
                melee(player, target, tactic.melee());
                return;
            }
            if (launch.runs()) {  // on after it until the jump, which the sprint carries forward
                double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.hypot(dx, dz);
                if (flat > 1e-6) { lineX = dx / flat; lineZ = dz / flat; }
                forward = 1;
                sprint = true;
            } else player.setSprinting(false);
            BodyBuild.aim(player, FightLogic.yaw(lineX, lineZ), WindLogic.PITCH_DOWN);
            var motion = player.getDeltaMovement();
            if (player.onGround() && launch.stands()) forward = ground(player).brake(motion.x * lineX + motion.z * lineZ);
            var step = launch.next(player.onGround(), player.getDeltaMovement().horizontalDistance(), WindLogic.CHARGE.equals(heldId(player)),
                    charge != null && player.getCooldowns().isOnCooldown(charge));
            if (step.selectCharge()) BodyBuild.selectItem(player, WindLogic.CHARGE);
            jump = step.jump();
            if (step.throwNow()
                    && player.gameMode.useItem(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND).consumesAction()) {
                launch.threw();
                flight.threw(ticks);
            }
            flight.held(launch.held());
        }

        /** The fall on the target: the mace in hand, drift toward it, swing on the last tick in reach, then the melee weapon. */
        private void fall(ServerPlayer player, LivingEntity target) {
            holdWeapon(player, params.weapon());
            var view = smashView(player, target);
            var act = SmashLogic.decide(view, SmashLogic.immune(launchStruck, ticks - blowTick));
            if (act.wield() == SmashLogic.Wield.MELEE) {  // landed, or no second blow can follow
                if (!launchStruck) giveUpSmash("missed"); else smashing = Smash.OVER;
                if (!player.onGround()) air = new Keys(-1, false);
                melee(player, target, tactic.melee());
                return;
            }
            faceLine(player, target);
            forward = act.move() == SmashLogic.Move.DRIFT ? 1 : -1;
            sprint = launch.runs() && forward > 0 && !act.strike();  // the blow itself is no sprint hit
            if (!sprint) player.setSprinting(false);
            if (act.strike() && player.isWithinEntityInteractionRange(target, 0)) {
                float before = target.getHealth();
                double fell = player.fallDistance;  // the hit forgives it
                strike(player, target);
                double dealt = FightLogic.dealt(before, target.getHealth());
                smashes++;
                smashDamage += dealt;
                flight.struck(fell, dealt);
                launchStruck = true;
                blowTick = ticks;
            }
        }

        /** Face along the line to the target, the pitch on the target. */
        private void faceLine(ServerPlayer player, LivingEntity target) {
            Vec3 eye = player.getEyePosition(), at = target.getBoundingBox().getCenter();
            BodyBuild.aim(player, FightLogic.yaw(lineX, lineZ), PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        }

        /** One look at the fall for SmashLogic: everything measured along the line from the body to the target. */
        private SmashLogic.View smashView(ServerPlayer player, LivingEntity target) {
            double dx = target.getX() - player.getX(), dz = target.getZ() - player.getZ(), flat = Math.hypot(dx, dz);
            if (flat > 1e-6) { lineX = dx / flat; lineZ = dz / flat; }  // steered at the target every tick
            double gap = dx * lineX + dz * lineZ, lateral = -dx * lineZ + dz * lineX;
            double seen = Double.NaN, lateralV = 0;
            if (targetStep != null) {
                seen = targetStep[0] * lineX + targetStep[1] * lineZ;
                lateralV = -targetStep[0] * lineZ + targetStep[1] * lineX;
            }
            boolean chasing = target instanceof net.minecraft.world.entity.Mob mob && mob.getTarget() == player;
            boolean archer = target instanceof net.minecraft.world.entity.monster.RangedAttackMob
                    && target.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem;
            double speed = target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            double intent = CritForecast.intent(chasing, archer, gap, Double.isNaN(seen) ? 0 : seen, speed);
            if (Double.isNaN(seen)) seen = intent;  // a new target: as it heads
            var motion = player.getDeltaMovement();
            boolean down = SmashLogic.down(player.onGround(), player.isInWater() || player.isInLava(), motion.y);
            return new SmashLogic.View(down, player.getY() - target.getY(), clearance(player), player.fallDistance, motion.y, gap,
                    target.getBbWidth() / 2, lateral, lateralV, seen, intent, target.onGround(),
                    motion.x * lineX + motion.z * lineZ, target.getBbHeight(), player.entityInteractionRange(),
                    swings(target) ? reachOf(target, dx, dz, flat) : 0);
        }

        /** How far the body can fall before it stands on something, up to {@link SmashLogic#LOOK_DOWN}. */
        private static double clearance(ServerPlayer player) {
            var box = player.getBoundingBox();
            var under = player.level().getBlockCollisions(player, box.expandTowards(0, -SmashLogic.LOOK_DOWN, 0));
            double solid = -net.minecraft.world.phys.shapes.Shapes.collide(net.minecraft.core.Direction.Axis.Y, box, under, -SmashLogic.LOOK_DOWN);
            return SmashLogic.clearance(solid, d -> player.level().containsAnyLiquid(box.move(0, -d, 0)));
        }

        /** Aim at the target; an enderman's legs, never its eyes (looking at them provokes it). */
        private void aim(ServerPlayer player, Entity target) {
            if (!tactic.noGaze()) { aimAt(player, target); return; }
            Vec3 eye = player.getEyePosition(), at = target.position().add(0, .5, 0);
            BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                    PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        }

        /** One step toward (sign 1) or away from (-1) the target when that cell is standable, safe, in the leash. */
        private void walk(ServerPlayer player, Entity target, int sign) {
            walk(player, target.getX() - player.getX(), target.getZ() - player.getZ(), sign);
        }

        /** As above along (toX, toZ), which the body faces. */
        private void walk(ServerPlayer player, double toX, double toZ, int sign) {
            if (FightSwim.floats(geometry(player), pose(player))) {
                climb = null;
                if (swims(player, sign * toX, sign * toZ)) forward = sign;
                return;
            }
            if (!player.onGround()) {
                if (climb != null && climb.forward() == sign && climb.pushing(player.getX(), player.getZ())) forward = sign;
                return;
            }
            climb = null;
            double dx = sign * toX, dz = sign * toZ;
            int code = stepCode(player, dx, dz);
            if (code == 0) return;
            forward = sign;
            if (code == 2) {
                jump = true;
                climb = FightLogic.Climb.of(player.getX(), player.getZ(), FightLogic.direction(dx, dz), sign);
            }
        }

        /** Whether a floating body may swim one cell that way, on over the water or out onto the bank (FightSwim), in the leash. */
        private boolean swims(ServerPlayer player, double dx, double dz) {
            int[] dir = FightLogic.direction(dx, dz);
            var on = FightSwim.next(geometry(player), pose(player), dir[0], dir[1]);
            return on != null && FightLogic.withinLeash(params.anchor(), params.leash(), (int) on.x(), on.y(), (int) on.z());
        }

        /** Whether the next step toward the target, straight or along the chase path, is a hop up. */
        private boolean stepsUp(ServerPlayer player, double dx, double dz) {
            if (chase == null) return stepCode(player, dx, dz) == 2;
            return chaseIndex < chase.size() && chase.get(chaseIndex)[1] > player.getY() + .25;
        }

        /** Whether a charge thrown down this far from the body's middle bursts at its feet: on a ledge's lip it falls past them, and lifts a third as high. */
        private static boolean footing(ServerPlayer player, double x, double z) {
            Vec3 feet = player.position().add(x, 0, z);
            return player.level().clip(new ClipContext(feet.add(0, .1, 0), feet.add(0, -.35, 0), ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player)).getType() != net.minecraft.world.phys.HitResult.Type.MISS;
        }

        /** 0: no safe cell that way; 1: walk; 2: walk and jump (a step up). */
        private int stepCode(ServerPlayer player, double dx, double dz) {
            if (!player.onGround()) return 0;
            return FightLogic.step(geometry(player), pose(player), dx, dz, params.anchor(), params.leash());
        }

        /** The terrain round the body, read once a tick. */
        private RouteGeometry geometry(ServerPlayer player) {
            if (terrain == null || terrainTick != ticks) { terrain = new RouteGeometry(reader.apply(player)); terrainTick = ticks; }
            return terrain;
        }
        private RouteGeometry terrain;
        private int terrainTick;

        /**
         * Every jump off the ground passes here, whichever technique asked for it: one that would come down off safe
         * ground (SafeHop) is made without the sprint, or else not at all, and the body goes on at a walk.
         */
        private void keepFooting(ServerPlayer player) {
            if (!jump || !player.onGround()) return;
            var at = pose(player);
            double yaw = Math.toRadians(player.getYRot()), ux = -Math.sin(yaw), uz = Math.cos(yaw);
            boolean run = sprint && forward > 0 && at.food() > EscapeLogic.SPRINT_FOOD;
            if (SafeHop.lands(geometry(player), at.x(), at.y(), at.z(), at.vx(), at.vz(), ux, uz, forward, run)) return;
            sprint = false;
            jump = run && SafeHop.lands(geometry(player), at.x(), at.y(), at.z(), at.vx(), at.vz(), ux, uz, forward, false);
        }

        /**
         * Toward the target: the straight step while it is open, else a chase path round what is in the way (a
         * ledge, a wall). With no path the body holds still and lets the target come (FightLogic.noPath); one
         * that keeps off ends the fight "unreachable".
         */
        private void approach(ServerPlayer player, Entity target) {
            if (chase == null) {
                if (leaping && !player.onGround()) { forward = 1; sprint = true; runIn(player, target); return; }
                leaping = false;
                double[] way = runIn(player, target);
                walk(player, way[0], way[1], 1);
                if (forward == 0 && packed) {  // its own way in is shut: straight, as the nearest does
                    aim(player, target);
                    way = new double[] {target.getX() - player.getX(), target.getZ() - player.getZ()};
                    walk(player, way[0], way[1], 1);
                }
                if (forward != 0) { leap(player, target, way); return; }  // the step is open
            }
            leaping = false;
            boolean moved = chase != null && Math.hypot(target.getX() - chasedAt[0], target.getZ() - chasedAt[1]) > 1.5;
            boolean stale = chase == null || moved || ticks - chasedTick >= CHASE_REPLAN;
            if (stale && player.onGround() && ticks >= nextChase) planChase(player, target);
            if (chase == null) return;
            int bx = (int) Math.floor(player.getX()), bz = (int) Math.floor(player.getZ());
            while (chaseIndex < chase.size() && (int) chase.get(chaseIndex)[0] == bx && (int) chase.get(chaseIndex)[2] == bz)
                chaseIndex++;
            if (chaseIndex >= chase.size()) { chase = null; return; }
            double[] next = chase.get(chaseIndex);
            if (Math.abs(next[0] - bx) + Math.abs(next[2] - bz) != 1) { chase = null; return; }  // knocked off it
            BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(next[0] + .5 - player.getX()), next[2] + .5 - player.getZ())), 0);
            forward = 1;
            sprint = true;
            jump = jump || next[1] > player.getY() + .25;
        }

        /** Whether the last way in was the body's own of a pack, not the straight one. */
        private boolean packed;
        /** In a sprint jump of a run, held until it lands. */
        private boolean leaping;
        /** The target's pace a tick, evened out over the hops and turns of the last half second. */
        private double runX, runZ;
        /** How fast it goes off from the body, evened out over a couple of seconds ({@link WindLogic.Course}), and whether a step was seen yet. */
        private double fleeing;
        private boolean paced;
        static final double RUN_SMOOTHING = .15;

        /**
         * The way in {dx, dz}, faced: straight at the target, or, for one of several hunting a player, the body's own side of
         * it ({@link Pack}), read off where the others stand now.
         */
        private double[] runIn(ServerPlayer player, Entity target) {
            packed = false;
            double[] straight = {target.getX() - player.getX(), target.getZ() - player.getZ()};
            if (params.pack().isEmpty() || !target.getUUID().equals(requested)) return straight;
            var pack = new java.util.ArrayList<Pack.Member>();
            pack.add(new Pack.Member(player.getUUID().toString(), player.getX(), player.getZ()));
            for (UUID id : params.pack())
                if (player.level().getEntity(id) instanceof LivingEntity mate && mate.isAlive())
                    pack.add(new Pack.Member(id.toString(), mate.getX(), mate.getZ()));
            double[] way = Pack.way(player.getUUID().toString(), pack, new Pack.Quarry(target.getX(), target.getZ(), runX, runZ));
            if (way == null) return straight;
            packed = true;
            packTicks++;
            BodyBuild.aim(player, FightLogic.yaw(way[0], way[1]), 0);
            return way;
        }

        /** Ticks run on a way of its own, and sprint jumps made on the run: evidence. */
        private int packTicks, leaps;

        /** Farther off than this a player is run at in sprint jumps, a quarter faster than the sprint, as people run. */
        static final double LEAP_FROM = 7;
        /** The same for this step: one that has to be caught before it can be launched at is leapt after all the way. */
        private double leapFrom = LEAP_FROM;

        private void leap(ServerPlayer player, Entity target, double[] way) {
            if (jump || !player.onGround() || !(target instanceof net.minecraft.world.entity.player.Player) || flatTo(player, (LivingEntity) target) <= leapFrom
                    || !EscapeLogic.sprint(player.getFoodData().getFoodLevel()) || !player.isSprinting()) return;
            sprint = true;
            if (leapsLevel(player, way)) { jump = true; leaping = true; leaps++; }
        }

        /** Whether a jump along the way has headroom and comes down on the level it leaves; keepFooting asks the rest. */
        private boolean leapsLevel(ServerPlayer player, double[] way) {
            var at = pose(player);
            double y = Math.rint(at.y() * 2) / 2, length = Math.hypot(way[0], way[1]), ux = way[0] / length, uz = way[1] / length;
            for (int i = 0; i <= 3; i++) {
                double x = at.x() + ux * i, z = at.z() + uz * i;
                if (!EscapeTask.headroom(geometry(player), x, z, y)
                        || !geometry(player).standable(new RouteMotor.Point((int) Math.floor(x), y, (int) Math.floor(z)))) return false;
            }
            return true;
        }

        /** A charge at the last archer that will kill it is made before the body leaves for its health ({@link LancePass#finishes}). */
        private boolean finishesCharge(ServerPlayer player) {
            if (pass == null || near.size() != 1) return false;
            var last = near.get(0);
            return last.isAlive() && !Profiles.presses(typeId(last)) && player.hasLineOfSight(last)
                    && LancePass.finishes(near.size(), last.getHealth(), alongTo(player, last));
        }

        /** A draw begun is let go before the time is up counts: a second's work, and the next order starts with it anyway. */
        private boolean finishesDraw(ServerPlayer player) {
            return player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
                    && ("snipe".equals(tactic.style()) || "kite".equals(tactic.style())) && ticks <= params.maxTicks() + CombatLogic.FULL_DRAW;
        }

        // -- keeping away and shooting (Kite)

        /** The heading run, when it was picked, ticks a foe has been on the body, and whether it has turned on that foe. */
        private int kiteWay = -1, kiteAt = -100, pressedFor, kiteTurns;
        private boolean turned;
        static final int KITE_LOOK = 4, PINNED = 12;
        static final double ON_BODY = 3.2, SHAKEN = 5, UNHURRIED = 16;

        /**
         * Runs from everyone after it and turns to shoot when there is room for a draw; with a foe on it that it does not
         * shake off, it turns on that one with the hand weapon, as a person does.
         */
        private void kite(ServerPlayer player, LivingEntity target) {
            var foes = new java.util.ArrayList<LivingEntity>(near);
            if (!foes.contains(target)) foes.add(target);
            for (UUID id : params.rivals())
                if (player.level().getEntity(id) instanceof LivingEntity foe && foe.isAlive() && !foes.contains(foe)) foes.add(foe);
            LivingEntity nearest = target;
            for (var foe : foes) nearest = nearer(player, nearest, foe);
            double gap = Math.sqrt(player.distanceToSqr(nearest));
            pressedFor = gap <= ON_BODY ? pressedFor + 1 : 0;
            if (pressedFor == PINNED && !turned) { turned = true; kiteTurns++; }
            if (gap >= SHAKEN) turned = false;
            if (turned) {
                stopDraw(player);
                leaping = false;
                melee(player, nearest, tactic.melee());
                return;
            }
            lowerShield(player);
            if (leaping && !player.onGround()) { forward = 1; sprint = true; return; }
            leaping = false;
            boolean drawing = player.isUsingItem();
            LivingEntity aim = player.hasLineOfSight(nearest) ? nearest : target;
            if (Kite.shoots(gap, drawing) && player.hasLineOfSight(aim)) {
                kiteWay = -1;
                holdWeapon(player, params.weapon());
                Vec3 from = player.getEyePosition().subtract(0, .1, 0), at = aim.getBoundingBox().getCenter();
                double[] shot = CombatLogic.aim(at.x - from.x, at.y - from.y, at.z - from.z, aim == target ? runX : 0, 0, aim == target ? runZ : 0,
                        CombatLogic.ARROW_SPEED);
                if (shot != null) BodyBuild.aim(player, (float) shot[0], (float) shot[1]);
                else aim(player, aim);
                draw(player, CombatLogic.FULL_DRAW, true, shot != null);
                return;
            }
            stopDraw(player);
            if (gap >= UNHURRIED && player.onGround()) { aim(player, nearest); return; }  // out of sight and far off: let them come
            if (!player.onGround()) { forward = kiteWay >= 0 ? 1 : 0; return; }
            if (ticks - kiteAt >= KITE_LOOK || kiteWay < 0) {
                var at = foes.stream().map(f -> new double[] {f.getX(), f.getZ()}).toList();
                kiteWay = Kite.way(player.getX(), player.getZ(), at, EscapeLogic.DX, EscapeLogic.DZ, runs(player), kiteWay);
                kiteAt = ticks;
            }
            int way = kiteWay;
            var steer = EscapeTask.turn(player, EscapeTask.look(pose(player), geometry(player), safe -> way >= 0 && safe[way] ? way : -1));
            if (steer.heading() < 0) { kiteWay = -1; return; }
            forward = 1;
            sprint = steer.sprint();
            jump = steer.jump();
            leaping = jump;
        }

        /** The cells round the body as {@link Kite} asks for them: each reached one's height is kept for the steps on from it. */
        private Kite.Ground runs(ServerPlayer player) {
            var geometry = geometry(player);
            var pose = pose(player);
            int bx = (int) Math.floor(pose.x()), bz = (int) Math.floor(pose.z());
            var floor = new java.util.HashMap<Long, Double>();
            var asked = new java.util.HashMap<Long, Boolean>();
            floor.put(0L, Math.rint(pose.y() * 2) / 2);
            return (x, z, h) -> asked.computeIfAbsent(((long) x << 32 | z & 0xffffffffL) * 8 + h, k -> {
                Double y = floor.get((long) x << 32 | z & 0xffffffffL);
                if (y == null) return false;
                var at = x == 0 && z == 0 ? pose : new RouteMotor.Pose(bx + x + .5, y, bz + z + .5, 0, 0, pose.yaw(), true, pose.food());
                Integer step = EscapeTask.nextCell(geometry, at, bx + x, bz + z, y, h);
                if (step == null) return false;
                floor.putIfAbsent((long) (x + EscapeLogic.DX[h]) << 32 | z + EscapeLogic.DZ[h] & 0xffffffffL, y + step);
                return true;
            });
        }

        private void planChase(ServerPlayer player, Entity target) {
            var steps = FightLogic.steps(geometry(player), player.getFoodData().getFoodLevel(),
                    params.anchor(), params.leash());
            double[] start = {Math.floor(player.getX()), Math.rint(player.getY() * 2) / 2, Math.floor(player.getZ())};
            var search = FightLogic.search(start, target.getX(), target.getY(), target.getZ(), CHASE_RANGE, steps,
                    FightLogic.CHASE_NODES);
            chase = search.path();
            chaseIndex = 0;
            chasedTick = ticks;
            chasedAt = new double[] {target.getX(), target.getZ()};
            if (chase != null) { noPathSince = -1; return; }
            if (noPathSince < 0) { noPathSince = ticks; noPathAt = Math.sqrt(player.distanceToSqr(target)); }
            nextChase = ticks + CHASE_RETRY;  // a failed search is not repeated every tick
            var exits = new java.util.ArrayList<Object>();  // feet y east, west, south, north (null: no step)
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                exits.add(steps.next((int) start[0], start[1], (int) start[2], d[0], d[1]));
            var lost = new LinkedHashMap<String, Object>();
            lost.put("from", java.util.List.of(start[0], start[1], start[2]));
            lost.put("to", java.util.List.of(round1(target.getX()), round1(target.getY()), round1(target.getZ())));
            lost.put("expanded", search.expanded());
            lost.put("exits", exits);
            lostPath = lost;
        }

        private static double round1(double v) { return Math.round(v * 10) / 10.0; }

        @Override public BodyRuntime.Controls controls(ServerPlayer player, int tick) {
            if (flying != null) return flying.controls(player, tick);  // the flight steers, not the fight
            keepFooting(player);
            // over its head in water it treads water through everything it does, or it fights on the bed until it drowns
            if (FightSwim.floats(geometry(player), pose(player))) jump = true;
            // an item in use (a draw) keeps the body held, so a release of the controls cannot end it
            if (forward == 0 && !jump && !player.isUsingItem()) return null;
            boolean run = sprint && forward > 0 && player.getFoodData().getFoodLevel() > EscapeLogic.SPRINT_FOOD;
            return new BodyRuntime.Controls("native-fight", tick, tick, tick + 2, 2, forward, 0, 0, 0, jump,
                    false, run, false, false, false, false, player.getInventory().getSelectedSlot());
        }

        @Override public void stop(ServerPlayer player) { if (player.isUsingItem()) player.stopUsingItem(); }

        @Override public Map<String, Object> result(ServerPlayer player) {
            account(player);  // a last look: an arrow may have landed since the step
            var out = new LinkedHashMap<String, Object>();
            out.put("kills", kills.count());
            if (kills.count() > 0) out.put("kill_types", new LinkedHashMap<>(new java.util.TreeMap<>(kills.types())));
            if (!hurt.taken().isEmpty()) out.put("hurt_by", new LinkedHashMap<>(new java.util.TreeMap<>(hurt.taken())));
            if (!player.isAlive() && hurt.last() != null) out.put("killed_by", hurt.last());
            if (raises > 0) { out.put("raises", raises); out.put("block_ticks", blockTicks); }
            out.put("hits", hits);
            out.put("crits", crits);
            out.put("shots", shots);
            out.put("damage", Math.round(damage * 10) / 10.0);
            out.put("style", tactic.style());
            out.put("ticks", ticks);
            out.put("health", player.getHealth());
            out.put("flees", flees);
            if (!fleeLog.isEmpty()) out.put("flee_log", fleeLog);
            if (Double.isFinite(closest)) out.put("closest", round1(closest));
            if (packTicks > 0) out.put("pack_ticks", packTicks);
            if (leaps > 0) out.put("leaps", leaps);
            if (kiteTurns > 0) out.put("kite_turns", kiteTurns);
            if (surger.surges() > 0) out.put("surges", surger.surges());
            if (crowdTicks > 0) { out.put("crowd_ticks", crowdTicks); out.put("crowd_swings", crowdSwings); }
            pusher.report(out);
            if (!lanceMoves.isEmpty()) out.put("lance", new LinkedHashMap<>(lanceMoves));
            if (!pushMoves.isEmpty()) out.put("push", new LinkedHashMap<>(pushMoves));
            if (tridentThrows > 0) { out.put("throws", tridentThrows); out.put("throw_returns", tridentReturns); }
            if (lunges > 0 || lungesHeld > 0) { out.put("lunges", lunges); out.put("lunges_held", lungesHeld); }
            if (!chargeLog.isEmpty()) out.put("charge_log", chargeLog);
            if ("smash".equals(tactic.style())) {
                // a blow that ended the fight ended the flight with it, before that could count it
                boolean last = flying != null && flyStrike != null && flyStrike.struck();
                out.put("smashes", smashes + (last ? 1 : 0));
                out.put("smash_damage", Math.round((smashDamage + (last ? flyStrike.dealt() : 0)) * 10) / 10.0);
                out.put("fall_taken", hurt.taken().getOrDefault("fall", 0.0));
                out.put("launches", launches);
                if (dives > 0) out.put("dives", dives);
                if (riptides > 0) out.put("riptides", riptides);
                if (shieldTicks > 0) out.put("shielded", shieldTicks);
                if (smashGivenUp != null) out.put("smash_given_up", smashGivenUp);
                var log = new java.util.ArrayList<>(flights.stream().map(SmashFlight::row).toList());
                if (neverLaunched != null) log.add(neverLaunched);
                if (!log.isEmpty()) out.put("smash_log", log);
                var flown = new java.util.ArrayList<>(flyLog);
                if (flying != null && flyStrike != null && flown.size() < FLEE_LOG) {  // the fight ended mid-flight: say so, the flight never got to
                    var row = new LinkedHashMap<String, Object>();
                    row.put("ended", "interrupted");
                    flyStrike.report(row);
                    flown.add(row);
                }
                if (!flown.isEmpty()) out.put("fly_log", flown);
            }
            if (requested != null) {
                out.put("killed", kills.has(requested.toString()));
                if (diedAt != null) out.put("at", diedAt);
            }
            out.put("end", "clear");
            return out;
        }

        /** The counters so far and, for an unreachable target, the last search that found no walk to it. */
        @Override public Map<String, Object> failure(ServerPlayer player) {
            var out = result(player);
            out.remove("end");
            if (lostPath != null) out.put("chase", lostPath);
            return out;
        }
    }

    /** The best weapon carried for plain melee ({@link FightLogic#weaponScore}). Null means an empty hand. */
    private static String bestWeapon(ServerPlayer player) {
        String best = null;
        int bestScore = 0;
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            int score = FightLogic.weaponScore(s.is(ItemTags.SWORDS), s.is(ItemTags.AXES), s.is(net.minecraft.world.item.Items.MACE), s.getMaxDamage());
            if (score > bestScore) { bestScore = score; best = BuiltInRegistries.ITEM.getKey(s.getItem()).toString(); }
        }
        return best;
    }

    private static int emptyHotbar(ServerPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) return i;
        return inv.getSelectedSlot();
    }

    // ---- use_entity
    static Map<String, Object> use(ServerPlayer player, JsonObject request) {
        Entity entity = find(player, request);
        checkReach(player, entity);
        BodyBuild.checkPermission(player, entity.blockPosition());
        if (request.has("item")) BodyBuild.selectItem(player, request.get("item").getAsString());
        aimAt(player, entity);
        String before = state(entity);
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(false);
        try {
            Vec3 local = entity.getBoundingBox().getCenter().subtract(entity.position());
            String held = snapshot(player);
            var result = player.interactOn(entity, InteractionHand.MAIN_HAND, local);
            // The game answers CONSUME to shears on a sheared sheep: judge by what changed, not by the result alone.
            if (!result.consumesAction() || (before.equals(state(entity)) && held.equals(snapshot(player)))) throw new BodyActions.Fail("no_effect");
            if (result instanceof net.minecraft.world.InteractionResult.Success s && s.shouldSwing()) player.swingAndResetAttackStrength(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
            var out = new LinkedHashMap<String, Object>();
            out.put("entity", entity.getUUID().toString());
            out.put("type", typeId(entity));
            out.put("result", result.getClass().getSimpleName());
            out.put("before", before);
            out.put("after", state(entity));
            return out;
        } finally {
            player.setShiftKeyDown(sneaking);
            if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        }
    }

    private static String snapshot(ServerPlayer player) {
        var sb = new StringBuilder();
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            var s = inv.getItem(i);
            if (!s.isEmpty()) sb.append(i).append(BuiltInRegistries.ITEM.getKey(s.getItem())).append(s.getCount()).append('/').append(s.getDamageValue()).append(';');
        }
        return sb.toString();
    }

    private static String state(Entity entity) {
        return leash(entity) + own(entity);
    }

    /** Taking a lead off changes nothing in the hand and nothing else on the animal. */
    private static String leash(Entity entity) {
        return entity instanceof net.minecraft.world.entity.Leashable led && led.isLeashed() ? "leashed " : "";
    }

    private static String own(Entity entity) {
        return entity instanceof Sheep sheep ? "sheared=" + sheep.isSheared() : entity instanceof LivingEntity living ? "health=" + living.getHealth() : "";
    }

}
