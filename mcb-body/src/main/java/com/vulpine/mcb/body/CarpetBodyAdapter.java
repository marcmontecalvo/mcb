package com.vulpine.mcb.body;

import carpet.CarpetSettings;
import carpet.fakes.ServerPlayerInterface;
import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import carpet.script.utils.Tracer;
import com.vulpine.mcb.body.mixin.PlayerStateAccessor;
import com.vulpine.mcb.core.body.InputStage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.food.FoodData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All Carpet implementation imports live here. Calls are exclusively on the server thread. */
public final class CarpetBodyAdapter {
    /** Faster than any fall (terminal ~3.9 blocks/tick): the body was moved by someone else. */
    private static final double TELEPORT_DISTANCE_SQR = 16;

    private final MinecraftServer server;
    private final ServerLevel level; // where it spawns
    private Vec3 spawnAt;
    private final String name;
    private final float initialYaw;
    private final float initialPitch;
    private boolean retired;
    private boolean initialized;
    private int stableTicks;
    private Vec3 lastPosition;
    private boolean commandedSpawn;
    private int spawnedAt;
    private boolean sawPlayer;
    private boolean ready;
    private boolean mining;
    private boolean using;
    private boolean guardInteractions;
    private boolean keepState;
    /** Blocks a tick: more than a body bobs in water, less than one falls into it with. */
    private static final double TREADS = 0.2;
    private GameType mode = GameType.SURVIVAL; // what the body plays in; decided at the spawn
    /**
     * The entity this adapter spawned, bound on first sight. A later body by the same name (the
     * companion respawning under its stable name) is never this adapter's to drive or kill: a
     * retired adapter that looked players up by name killed the respawned companion every tick.
     */
    private ServerPlayer own;

    public CarpetBodyAdapter(MinecraftServer server, ServerLevel level, Vec3 spawnAt, String name, float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || yaw < -180 || yaw >= 180
                || pitch < -90 || pitch > 90) throw new IllegalArgumentException("invalid_initial_heading");
        this.server = server;
        this.level = level;
        this.spawnAt = spawnAt;
        this.name = name;
        this.initialYaw = yaw;
        this.initialPitch = pitch;
    }

    /** Opt in before spawn: the first-poll reset then keeps the saved inventory, health, food and effects. */
    public void keepState(boolean keep) { this.keepState = keep; }

    public String name() { return name; }

    public ServerPlayer player() {
        var player = server.getPlayerList().getPlayerByName(name);
        if (!(player instanceof EntityPlayerMPFake)) return null;
        // Unbound and retired: a spawn that resolved after retirement is still ours to remove.
        if (own == null && !retired) own = player;
        return own == null || player == own ? player : null;
    }

    /** Whether this adapter has seen the entity it spawned. */
    public boolean bound() { return own != null; }

    /** Retired, and the entity it spawned has left the server: nothing is left to remove. */
    public boolean finished() {
        return retired && own != null && server.getPlayerList().getPlayerByName(name) != own;
    }

    /** Whether the player is any Carpet fake player (a body), not a connected human. */
    static boolean isFakePlayer(ServerPlayer player) { return player instanceof EntityPlayerMPFake; }

    public boolean owns(ServerPlayer player) {
        return name.equals(player.getName().getString()) && player instanceof EntityPlayerMPFake
                && (own == null || player == own);
    }

    private EntityPlayerActionPack pack() {
        var player = player();
        if (player == null) throw new IllegalStateException("body_not_registered");
        return ((ServerPlayerInterface) player).getActionPack();
    }

    private int command(String command) throws Exception {
        return ServerCommand.run(server.createCommandSourceStack(), command);
    }

    /** {@link ComeBack#to} in this world: nothing in the way, no water or lava round the next place, and ground under it. */
    static Vec3 clear(ServerLevel level, Vec3 at) {
        for (int dx = -16; dx <= 16; dx += 16) { // blocks of a chunk that is not loaded collide with nothing
            for (int dz = -16; dz <= 16; dz += 16) level.getChunk(BlockPos.containing(at.add(dx, 0, dz)));
        }
        var size = EntityTypes.PLAYER.getDimensions();
        return ComeBack.to(at, spot -> !pit(level, spot) && level.noCollision(size.makeBoundingBox(spot).deflate(1e-4)),
            spot -> !level.containsAnyLiquid(size.makeBoundingBox(spot)) && !level.noCollision(size.makeBoundingBox(spot.add(0, -.1, 0)).deflate(1e-4)));
    }

    /** In or over a cauldron or a composter: without room over the rim there is no way out of those for a body. */
    private static boolean pit(ServerLevel level, Vec3 spot) {
        var at = BlockPos.containing(spot);
        for (int down = 0; down <= 3; down++) { // it is looked for up to two blocks over the place, and falls back in from there
            var block = level.getBlockState(at.below(down)).getBlock();
            if (block instanceof net.minecraft.world.level.block.AbstractCauldronBlock || block instanceof net.minecraft.world.level.block.ComposterBlock) return true;
        }
        return false;
    }

    public int spawn(boolean viaCommand) throws Exception {
        if (retired) throw new IllegalStateException("body_retired");
        if (server.getPlayerList().getPlayerByName(name) != null) {
            throw new IllegalStateException("name_already_registered");
        }
        // This is a dedicated loopback lab; authenticated human joins stay enabled.
        command("carpet allowSpawningOfflinePlayers true");
        if (!CarpetSettings.allowSpawningOfflinePlayers) throw new IllegalStateException("offline_fakes_disabled");
        // Seed only this newly allocated lab identity. Cached resolver add() is memory-only
        // in the pinned game; this avoids OldUsersConverter's synchronous Mojang lookup.
        server.services().nameToIdCache().add(NameAndId.createOffline(name));
        // Read before Carpet logs the player in: it saves the mode it is given over the one in the file.
        if (keepState && BodyReset.creative(true, server.getPlayerList().loadPlayerData(NameAndId.createOffline(name))
                .flatMap(saved -> saved.getInt("playerGameType")).orElse(null))) mode = GameType.CREATIVE;
        commandedSpawn = viaCommand;
        spawnedAt = server.getTickCount();
        if (keepState) spawnAt = clear(level, spawnAt);
        if (viaCommand) {
            return command("player " + name + " spawn at " + spawnAt.x + " " + spawnAt.y + " "
                    + spawnAt.z + " facing " + initialYaw + " " + initialPitch + " in " + LiveWorlds.name(level) + " in " + mode.getName());
        }
        return EntityPlayerMPFake.createFake(name, server, spawnAt, initialYaw, initialPitch,
                level.dimension(), mode, false) ? 1 : 0;
    }

    /**
     * Ready after registration, explicit state overwrite and settling. A body that the lab
     * (or anyone) parks in another game mode or teleports must settle again before it is ready.
     */
    /** A jump of {@code movedSqr} (squared) in one tick is a teleport unless the body's own {@code speed} carries it that far. */
    static boolean teleported(double movedSqr, double speed) {
        if (movedSqr <= TELEPORT_DISTANCE_SQR) return false;
        double carried = speed * 1.25 + 1;
        return movedSqr > carried * carried;
    }

    /**
     * Set down for good, as far as one tick shows. A body in water treads it: it bobs and never stands, and one that had to stand
     * still first heard no order for as long as it swam (December 30). There, falling no more is enough.
     */
    static boolean still(double movedSqr, boolean stands, boolean inWater) {
        return stands ? movedSqr < 1e-8 : inWater && movedSqr < TREADS * TREADS;
    }

    public String pollReady() {
        var player = player();
        if (retired) {
            leave(player); // a spawn that resolved after the body was retired
            return "retired";
        }
        if (player == null) return sawPlayer ? "disconnected_or_dead" : "resolving_profile";
        sawPlayer = true;
        if (!initialized) {
            resetState();
            initialized = true;
        }
        if (!player.isAlive()) return "dead";
        var position = player.position();
        // survival and creative bodies both work: a creative body flies, places for free and breaks instantly
        if (!player.gameMode.isSurvival() && !player.isCreative()) {
            ready = false; stableTicks = 0; lastPosition = position;
            return "not_survival";
        }
        if (lastPosition != null && teleported(position.distanceToSqr(lastPosition), player.getDeltaMovement().length())) {
            ready = false; stableTicks = 0;
        }
        if (ready) { lastPosition = position; return "ready"; }
        if (lastPosition != null && still(position.distanceToSqr(lastPosition), player.onGround() || player.isCreative(), player.isInWater())) {
            stableTicks++;
        } else stableTicks = 0;
        lastPosition = position;
        ready = stableTicks >= 3;
        return ready ? "ready" : "settling";
    }

    public int age() { return server.getTickCount() - spawnedAt; }

    private void resetState() {
        var player = player();
        if (player == null) throw new IllegalStateException("body_not_registered");
        release();
        var steps = BodyReset.steps(keepState);
        resetPlayer(player, steps);
        if (steps.contains(BodyReset.Step.SELECT_FIRST_SLOT)) player.getInventory().setSelectedSlot(0);
        player.onUpdateAbilities();
        stableTicks = 0;
        ready = false;
        lastPosition = null;
    }

    /**
     * The player at the spawn pose, in survival or (keep_state) the creative mode it left in. Steps outside keep_state also overwrite what Carpet restored
     * (inventory, equipment, effects, attributes, health, food); keep_state leaves all of that as saved.
     */
    private void resetPlayer(ServerPlayer player, Set<BodyReset.Step> steps) {
        player.stopRiding();
        player.gameMode.changeGameModeForPlayer(mode);
        if (steps.contains(BodyReset.Step.CLEAR_INVENTORY)) player.getInventory().clearContent();
        if (steps.contains(BodyReset.Step.CLEAR_EQUIPMENT))
            for (var slot : EquipmentSlot.values()) player.setItemSlot(slot, ItemStack.EMPTY);
        if (steps.contains(BodyReset.Step.CLEAR_EFFECTS)) player.removeAllEffects();
        if (steps.contains(BodyReset.Step.RESET_ATTRIBUTES)) {
            var defaults = Player.createAttributes().build();
            for (var value : BuiltInRegistries.ATTRIBUTE) {
                var attribute = BuiltInRegistries.ATTRIBUTE.wrapAsHolder(value);
                var instance = player.getAttribute(attribute);
                if (instance != null) {
                    instance.removeModifiers();
                    instance.setBaseValue(defaults.getBaseValue(attribute));
                }
            }
        }
        if (steps.contains(BodyReset.Step.RESET_HEALTH_AND_FOOD)) {
            player.setHealth(player.getMaxHealth());
            ((PlayerStateAccessor) player).mcbbody$setFoodData(new FoodData());
        }
        player.getAbilities().flying = false;
        player.getAbilities().mayfly = false;
        player.getAbilities().instabuild = false;
        player.getAbilities().invulnerable = false;
        player.getAbilities().mayBuild = true;
        player.getAbilities().setWalkingSpeed(0.1F);
        player.getAbilities().setFlyingSpeed(0.05F);
        if (mode == GameType.CREATIVE) mode.updatePlayerAbilities(player.getAbilities());
        player.setPermanentlyInvulnerable(false);
        player.setPose(Pose.STANDING);
        if (steps.contains(BodyReset.Step.CLEAR_FIRE_AND_FREEZE)) {
            player.clearFire();
            player.clearFreeze();
        }
        player.fallDistance = 0;
        player.hurtTime = 0;
        player.setInvulnerableTime(0);
        player.teleportTo(level, spawnAt.x, spawnAt.y, spawnAt.z, Set.of(), initialYaw, initialPitch, true);
        player.setDeltaMovement(Vec3.ZERO);
    }

    /** The controls held right now, as the shared script format keeps them (null when released): what MoveRecorder writes. */
    private com.vulpine.mcb.core.body.MoveScript.Held heldNow;

    public com.vulpine.mcb.core.body.MoveScript.Held held() {
        return heldNow == null ? com.vulpine.mcb.core.body.MoveScript.Held.NONE : heldNow;
    }

    /** What the item in use does to the walk, read off the item as the client does (LocalPlayer.itemUseSpeedMultiplier). */
    private static InputStage.Use use(ServerPlayer player) {
        if (!player.isUsingItem()) return InputStage.Use.NONE;
        var effects = player.getUseItem().getOrDefault(net.minecraft.core.component.DataComponents.USE_EFFECTS,
                net.minecraft.world.item.component.UseEffects.DEFAULT);
        return new InputStage.Use(effects.speedMultiplier(), effects.canSprint());
    }

    public void controls(BodyRuntime.Controls control) {
        heldNow = new com.vulpine.mcb.core.body.MoveScript.Held(control.forward(), control.strafe(), control.yaw_delta(),
                control.jump(), control.sprint(), control.sneak(), control.use_hold(), control.pitch_delta(), null);
        var pack = pack();
        // Preserve a continuous mining action across renewed holds (do not reset break progress).
        // A body has no client, so the client's input stage is ours (InputStage): use, sneak, crawl and Swift Sneak
        // scale the keys, a diagonal is squared, and a sprint ends on a wall, hunger or wading. Carpet's own sneak
        // factor would slow the keys a second time, so the pack never sneaks; the shift key is set on the player.
        var self = player();
        if (self != null) {
            var keys = InputStage.apply(new InputStage.State(control.forward(), control.strafe(), control.sneak(),
                    control.sprint(), self.isVisuallyCrawling(), use(self), self.isPassenger(),
                    self.getAttributeValue(Attributes.SNEAKING_SPEED), self.getFoodData().getFoodLevel(),
                    self.hasEffect(MobEffects.BLINDNESS), self.isFallFlying(), self.isInWater(), self.isUnderWater(),
                    self.isSprinting(), self.horizontalCollision && !self.minorHorizontalCollision, self.isSwimming()));
            var fed = InputStage.beforeServerScale(keys); // the server scales the keys by 0.98 once more (applyInput)
            pack.setForward((float) fed.forward());
            pack.setStrafing((float) fed.strafe());
            pack.setSneaking(false);
            self.setShiftKeyDown(control.sneak());
            pack.setSprinting(keys.sprint());
            // LocalPlayer.goDownInWater: a sneaking swimmer sinks faster
            if (control.sneak() && self.isInWater() && self.isAffectedByFluids())
                self.setDeltaMovement(self.getDeltaMovement().add(0, -InputStage.WATER_DOWN, 0));
        } else {
            pack.setForward((float) control.forward());
            pack.setStrafing((float) control.strafe());
            pack.setSneaking(control.sneak());
            pack.setSprinting(control.sprint());
        }
        pack.turn((float) control.yaw_delta(), (float) control.pitch_delta());
        pack.setSlot(control.hotbar_slot() + 1);
        // Carpet's "once" jump acts only on the ground; swimming up and climbing
        // need the key held (Baritone holds jump in water and on ladders). Live run
        // 20261030T200723012823Z R1: a swimmer sank 2.5 blocks under its route. Lava is the same: the lava-sink
        // recording went down with jump held until it stood on the bottom.
        var body = player();
        boolean hold = control.jump() && body != null
                && InputStage.holdsJump(body.onGround(), body.isInWater(), body.isInLava(), body.onClimbable());
        pack.start(EntityPlayerActionPack.ActionType.JUMP, !control.jump() ? null
                : hold ? EntityPlayerActionPack.Action.continuous() : EntityPlayerActionPack.Action.once());
        if (control.mine()) {
            if (!mining) pack.start(EntityPlayerActionPack.ActionType.ATTACK, EntityPlayerActionPack.Action.continuous());
        } else {
            pack.start(EntityPlayerActionPack.ActionType.ATTACK, control.attack_pulse()
                    ? EntityPlayerActionPack.Action.once() : null);
        }
        mining = control.mine();
        if (control.use_hold()) {
            if (!using) pack.start(EntityPlayerActionPack.ActionType.USE, EntityPlayerActionPack.Action.continuous());
        } else pack.start(EntityPlayerActionPack.ActionType.USE, control.use_pulse()
                ? EntityPlayerActionPack.Action.once() : null);
        using = control.use_hold();
        guardInteractions = control.mine() || control.attack_pulse()
                || control.use_hold() || control.use_pulse();
    }

    /** Carpet traces to 4.5 for entities too. Apply ordinary player's actual reach checks. */
    public boolean guardReach() {
        var player = player();
        if (player == null || !guardInteractions) return false;
        var hit = Tracer.rayTrace(player, 1, 4.5, false);
        boolean legal = true;
        if (hit instanceof EntityHitResult entity) {
            legal = player.isWithinEntityInteractionRange(entity.getEntity(), 0);
        } else if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
            legal = player.isWithinBlockInteractionRange(block.getBlockPos(), 0);
        }
        if (!legal) {
            pack().start(EntityPlayerActionPack.ActionType.ATTACK, null);
            pack().start(EntityPlayerActionPack.ActionType.USE, null);
            mining = false; using = false; guardInteractions = false;
            return true;
        }
        return false;
    }

    /** Whether the eye ray to a point meets an entity Carpet's attack would hit (a mob, a player) before it. */
    static boolean entityOnRay(ServerPlayer player, Vec3 point) {
        Vec3 eye = player.getEyePosition();
        var box = player.getBoundingBox().expandTowards(point.subtract(eye)).inflate(1);
        return Tracer.rayTraceEntities(player, eye, point, box, e -> !e.isSpectator() && e.isPickable(),
                eye.distanceToSqr(point)) != null;
    }

    /** Lets go of the way keys until the next controls: the body looks elsewhere this tick. */
    void still() {
        if (player() != null) pack().setForward(0).setStrafing(0);
    }

    public void release() {
        heldNow = null;
        if (player() != null) pack().stopAll();
        mining = false;
        using = false;
        guardInteractions = false;
    }

    public void retire() {
        release();
        retired = true;
        leave(player());
    }

    /**
     * Takes the body off the server now. Carpet's own {@code kill} queues the removal for a later task, so a spawn under
     * the same name in this call (a controller that came back for its body) would still find the old one registered.
     * Every caller runs between ticks, never while entities are ticking.
     */
    private static void leave(ServerPlayer player) {
        if (player != null) {
            player.connection.onDisconnect(new DisconnectionDetails(Component.literal("Lab body removed")));
        }
    }

    public Map<String, Object> observe() {
        var player = player();
        if (player == null) return Map.of("registered", false, "name", name);
        var inventory = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            var stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            var entry = new java.util.LinkedHashMap<String, Object>();
            entry.put("slot", i);
            entry.put("item", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            entry.put("count", stack.getCount());
            if (stack.isDamageableItem()) { entry.put("damage", stack.getDamageValue()); entry.put("max_damage", stack.getMaxDamage()); }
            BodyEnchantments.describe(stack, entry);  // the host reads a trident's Loyalty (it is thrown only if it comes back)
            BodyPotion.describe(stack, entry);  // a potion's id and effects (also splash, lingering and tipped arrows)
            inventory.add(entry);
        }
        var p = player.position();
        var v = player.getDeltaMovement();
        var ray = player.pick(player.blockInteractionRange(), 1, false);
        Map<String, Object> hit = Map.of("type", ray.getType().toString());
        if (ray instanceof BlockHitResult block && ray.getType() == HitResult.Type.BLOCK) {
            var pos = block.getBlockPos();
            hit = Map.of("type", "BLOCK", "position", List.of(pos.getX(), pos.getY(), pos.getZ()),
                    "face", block.getDirection().toString(), "block",
                    BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(pos).getBlock()).toString());
        }
        return Map.ofEntries(
                Map.entry("registered", true), Map.entry("name", name),
                Map.entry("position", List.of(p.x, p.y, p.z)),
                Map.entry("velocity", List.of(v.x, v.y, v.z)),
                Map.entry("yaw", player.getYRot()), Map.entry("pitch", player.getXRot()),
                Map.entry("on_ground", player.onGround()), Map.entry("health", player.getHealth()),
                Map.entry("food", player.getFoodData().getFoodLevel()),
                Map.entry("air", player.getAirSupply()), Map.entry("max_air", player.getMaxAirSupply()),
                Map.entry("saturation", player.getFoodData().getSaturationLevel()),
                Map.entry("absorption", player.getAbsorptionAmount()),
                Map.entry("effects", BodyPotion.activeEffects(player)),
                Map.entry("fire_ticks", Math.max(0, player.getRemainingFireTicks())),
                Map.entry("time_of_day", (int) Math.floorMod(player.level().getDefaultClockTime(), 24000L)),
                Map.entry("mode", player.gameMode.getGameModeForPlayer().getName()),
                Map.entry("pose", player.getPose().toString()), Map.entry("alive", player.isAlive()),
                Map.entry("sprinting", player.isSprinting()),
                Map.entry("inventory", List.copyOf(inventory)), Map.entry("ray", hit),
                Map.entry("block_reach", player.blockInteractionRange()),
                Map.entry("entity_reach", player.entityInteractionRange()),
                Map.entry("attack_strength", player.getAttackStrengthScale(0)),
                Map.entry("spawn_method", commandedSpawn ? "carpet_command" : "carpet_api"));
    }
}
