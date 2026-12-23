package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The trial op (TrialLogic parses it): sets the scene for one combat trial on the play
 * server. Order: move to the surface (when asked), clear the area, then the inventory,
 * give, wear (when asked), heal, set the time, summon. Every registry id is checked before anything
 * changes; a summon with no room where it would stand fails (never left to suffocate in
 * a hillside). Docs:
 * docs/COMBAT.md, "Measuring a fight".
 */
final class BodyTrial {
    private BodyTrial() {}

    /** Entities a trial summoned carry this tag; a later clear removes them first. */
    static final String TAG = "mcb_trial";

    /** The give entries as item stacks: every item, potion and enchantment id checked before anything changes. */
    static List<ItemStack> stacks(ServerPlayer player, List<TrialLogic.Give> gives) {
        var stacks = new ArrayList<ItemStack>();
        for (var give : gives) {
            var id = Identifier.tryParse(give.item());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new BodyActions.Fail("unknown_item");
            var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(id), give.count());
            if (give.potion() != null) {
                var potion = BodyPotion.lookup(give.potion());
                if (potion == null) throw new BodyActions.Fail("unknown_potion");
                stack.set(DataComponents.POTION_CONTENTS, new PotionContents(potion));
            }
            var enchantments = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            for (var level : give.enchantments().entrySet()) {
                var key = Identifier.tryParse(level.getKey());
                var holder = key == null ? null
                        : enchantments.get(ResourceKey.create(Registries.ENCHANTMENT, key)).orElse(null);
                if (holder == null) throw new BodyActions.Fail("unknown_enchantment");
                stack.enchant(holder, level.getValue());
            }
            stacks.add(stack);
        }
        return stacks;
    }

    /**
     * Survival-legal arena kit stacks: checked against the arena kit rules under {@code limits}, then the live registry's
     * {@code canEnchant}, max level and conflicts.
     */
    static List<ItemStack> arenaStacks(ServerPlayer player, List<TrialLogic.Give> gives,
                                       com.vulpine.mcb.core.arena.kit.Limits limits) {
        KitGive.check(gives, limits);
        var stacks = new ArrayList<ItemStack>();
        var enchantments = player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for (var give : gives) {
            var id = Identifier.tryParse(give.item());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new BodyActions.Fail("unknown_item");
            var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(id), give.count());
            if (give.potion() != null) {
                var potion = BodyPotion.lookup(give.potion());
                if (potion == null) throw new BodyActions.Fail("unknown_potion");
                stack.set(DataComponents.POTION_CONTENTS, new PotionContents(potion));
            }
            var applied = new ArrayList<net.minecraft.core.Holder<Enchantment>>();
            for (var level : give.enchantments().entrySet()) {
                var key = Identifier.tryParse(level.getKey());
                var holder = key == null ? null
                        : enchantments.get(ResourceKey.create(Registries.ENCHANTMENT, key)).orElse(null);
                if (holder == null) throw new BodyActions.Fail("unknown_enchantment");
                int lvl = level.getValue();
                if (!holder.value().canEnchant(stack)) throw new BodyActions.Fail("incompatible_enchantment");
                if (lvl < 1 || lvl > holder.value().getMaxLevel()) throw new BodyActions.Fail("illegal_enchantment_level");
                for (var prev : applied) {
                    if (!Enchantment.areCompatible(prev, holder)) {
                        throw new BodyActions.Fail("conflicting_enchantments");
                    }
                }
                stack.enchant(holder, lvl);
                applied.add(holder);
            }
            stacks.add(stack);
        }
        return stacks;
    }

    /** Copies of the stacks into the inventory (more than a stack goes in as several); one that does not fit fails. */
    static int give(ServerPlayer player, List<ItemStack> stacks) {
        int given = 0;
        for (var stack : stacks) {
            int left = stack.getCount();
            while (left > 0) {
                int n = Math.min(left, stack.getMaxStackSize());
                if (!player.getInventory().add(stack.copyWithCount(n))) throw new BodyActions.Fail("inventory_full");
                left -= n;
            }
            given++;
        }
        if (given > 0) player.containerMenu.broadcastChanges();
        return given;
    }

    /** Full health and food, no fire, no effects. */
    static void heal(ServerPlayer player) {
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5f);
        player.clearFire();
        player.removeAllEffects();
    }

    static Map<String, Object> run(MinecraftServer server, ServerPlayer player, JsonObject request) {
        var trial = TrialLogic.parse(request);
        var stacks = stacks(player, trial.give());
        for (var summon : trial.summon()) {
            var id = Identifier.tryParse(summon.type());
            if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) throw new BodyActions.Fail("unknown_entity");
        }
        if (trial.scene() != null) leaveEnd(player);
        var level = player.level();
        var out = new LinkedHashMap<String, Object>();
        // before the feet are read: the ground put back can lift the body
        boolean fights = !trial.summon().isEmpty();
        int restored = trial.scene() != null || fights ? restoreScene(player) : 0;
        BlockPos feet = player.blockPosition();
        if (trial.surface()) {  // out of a hole or a cave: the trial is fought in the open
            int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet.getX(), feet.getZ());
            if (ground != feet.getY()) {
                player.teleportTo(level, feet.getX() + .5, ground, feet.getZ() + .5, java.util.Set.of(),
                        player.getYRot(), player.getXRot(), true);
                feet = new BlockPos(feet.getX(), ground, feet.getZ());
            }
            out.put("surface", ground);
        }
        if (trial.scene() != null || fights)
            out.put("scene", scene(player, feet, trial.scene() != null ? trial.scene() : TrialScene.NONE, restored, fights));
        // before the clear: nothing new walks in between the clear and the summon
        if (trial.naturalSpawns() != null) out.put("natural_spawns", stageNaturalSpawns(server, trial.naturalSpawns()));
        if (trial.clear() > 0) out.put("cleared", clear(player, trial.clear()));
        if (trial.clearInventory()) player.getInventory().clearContent();
        int given = give(player, stacks);  // a trial that does not fit is a bad setup
        // on before the summon: the session dresses only an idle body, and the summon wakes the guard at once
        if (trial.wear()) out.put("wear", BodyGear.wear(player));
        if (trial.heal()) heal(player);
        if (trial.time() != null) {
            long now = level.getDefaultClockTime(), day = now - Math.floorMod(now, 24000L);
            long total = day + trial.time() < now ? day + 24000L + trial.time() : day + trial.time();  // forward only
            level.dimensionType().defaultClock().ifPresent(clock -> server.clockManager().setTotalTicks(clock, total));
            out.put("time", trial.time());
        }
        // before the summon: a mob is dressed for the difficulty it spawns in
        if (trial.difficulty() != null) out.put("difficulty", stageDifficulty(server, trial.difficulty()));
        if (trial.weather() != null) out.put("weather", stageWeather(server, level, trial.weather()));
        var summoned = new ArrayList<Map<String, Object>>();
        for (var summon : trial.summon()) {
            var type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(summon.type()));
            Entity entity = type.create(level, EntitySpawnReason.COMMAND);
            if (entity == null) throw new BodyActions.Fail("cannot_create_entity");
            BlockPos at = summon.distance() != null ? inSight(player, feet, entity, summon.distance())
                    : atOffset(player, feet, entity, summon, trial.surface());
            entity.addTag(TAG);
            if (entity instanceof Mob mob) {
                // as a natural spawn: a skeleton gets its bow, a zombie maybe a sword
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.COMMAND, null);
                if (summon.helmet()) {  // undead burn by day; a helmet keeps a day trial fair
                    mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
                    mob.setDropChance(EquipmentSlot.HEAD, 0f);
                }
            }
            level.addFreshEntity(entity);
            summoned.add(Map.of("type", summon.type(), "uuid", entity.getUUID().toString(),
                    "at", List.of(at.getX(), at.getY(), at.getZ())));
        }
        out.put("monsters", monsters(level, feet));
        out.put("given", given);
        out.put("summoned", summoned);
        out.put("health", player.getHealth());
        return out;
    }

    /** Runs a TrialLogic.command as the server's own console (what an operator types); the command does the rest. */
    private static void operate(MinecraftServer server, String field, String value) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), TrialLogic.command(field, value));
    }

    /** The difficulty set with the server's difficulty command; a locked or unchanged world is reported, not ignored. */
    private static String stageDifficulty(MinecraftServer server, String name) {
        operate(server, "difficulty", name);
        var now = server.getWorldData().getDifficulty().getSerializedName();
        if (!now.equals(name)) throw new BodyActions.Fail("difficulty_not_set");
        return now;
    }

    /** Why monsters do or do not spawn here: what the game counts against their cap, by type, and what else it asks. */
    private static Map<String, Object> monsters(net.minecraft.server.level.ServerLevel level, BlockPos at) {
        var out = new java.util.TreeMap<String, Object>();
        var state = level.getChunkSource().getLastSpawnState();
        if (state != null) {
            out.put("counted", state.getMobCategoryCounts().getInt(net.minecraft.world.entity.MobCategory.MONSTER));
            out.put("chunks", state.getSpawnableChunkCount());
        }
        var loaded = new java.util.TreeMap<String, Integer>();
        for (var e : level.getAllEntities())
            if (e instanceof Mob mob && mob.getType().getCategory() == net.minecraft.world.entity.MobCategory.MONSTER)
                loaded.merge(BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString(), 1, Integer::sum);
        out.put("loaded", loaded);
        out.put("light", level.getMaxLocalRawBrightness(at));
        out.put("sky_darken", level.getSkyDarken());
        out.put("difficulty", level.getDifficulty().getSerializedName());
        return out;
    }

    /** Natural spawning set with the server's gamerule command; what the rule holds afterwards is checked. */
    private static String stageNaturalSpawns(MinecraftServer server, String name) {
        operate(server, "natural_spawns", name);
        String now = server.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS) ? "on" : "off";
        if (!now.equals(name)) throw new BodyActions.Fail("natural_spawns_not_set");
        server.updateMobSpawningFlags();  // the game does so for spawn_monsters only: else monsters wait for a restart
        return now;
    }

    /** The weather set with the server's weather command; what the world holds afterwards is checked. */
    private static String stageWeather(MinecraftServer server, Level level, String name) {
        operate(server, "weather", name);
        var weather = ((net.minecraft.server.level.ServerLevel) level).getWeatherData();
        String now = weather.isThundering() ? "thunder" : weather.isRaining() ? "rain" : "clear";
        if (!now.equals(name)) throw new BodyActions.Fail("weather_not_set");
        return now;
    }

    /** A cell of a built scene: the level it is in and its block. */
    private record Cell(Level level, BlockPos pos) {}

    /** What each body's scene overwrote; the server thread alone runs trial ops. */
    private static final TrialScene.Ledger<Cell, BlockState> SCENES = new TrialScene.Ledger<>();
    /** Blocks change without neighbor updates: a scene is set and put back as a whole. */
    private static final int SET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    /**
     * The preset (when it is not "none") is built around the body's feet; the last scene was put back already
     * ({@code restored} cells).
     * Every block id and every cell is checked before the first block changes: a block entity (a chest) in the way
     * is refused, since putting the block state back would not bring its contents.
     * With {@code fights} the ground around the feet is claimed too, scene or not, so what the fight digs or places
     * is put back with it; a block entity there is left out of the claim, not refused.
     */
    private static Map<String, Object> scene(ServerPlayer player, BlockPos feet, String name, int restored,
                                             boolean fights) {
        var out = new LinkedHashMap<String, Object>();
        out.put("restored", restored);
        boolean built = !name.equals(TrialScene.NONE);
        if (!built && !fights) return out;
        var level = player.level();
        List<TrialScene.Edit> plan = built ? TrialScene.plan(name) : List.of();
        var cells = new ArrayList<Cell>(plan.size());
        var states = new ArrayList<BlockState>(plan.size());
        for (var edit : plan) {
            var id = Identifier.tryParse(edit.block());
            if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) throw new BodyActions.Fail("unknown_block");
            var pos = feet.offset(edit.dx(), edit.dy(), edit.dz());
            if (level.getBlockEntity(pos) != null) throw new BodyActions.Fail("scene_blocked_by_block_entity");
            cells.add(new Cell(level, pos));
            states.add(BuiltInRegistries.BLOCK.getValue(id).defaultBlockState());
        }
        var claim = new ArrayList<>(cells);
        if (fights) for (var at : TrialScene.ground()) {
            var pos = feet.offset(at.dx(), at.dy(), at.dz());
            if (level.isInWorldBounds(pos) && level.getBlockEntity(pos) == null) claim.add(new Cell(level, pos));
        }
        SCENES.claim(player.getUUID().toString(), claim, cell -> cell.level().getBlockState(cell.pos()));
        for (int i = 0; i < cells.size(); i++) level.setBlock(cells.get(i).pos(), states.get(i), SET);
        if (built) {
            out.put("name", name);
            out.put("cells", cells.size());
        }
        return out;
    }

    private static final int LIFT_MAX = 12;

    /** Puts the body's last scene back as it was, the body lifted out of any ground that buries it; how many cells changed back. */
    static int restoreScene(ServerPlayer player) {
        var back = SCENES.release(player.getUUID().toString());
        int changed = 0;
        for (var cell : back.entrySet())
            if (cell.getKey().level().setBlock(cell.getKey().pos(), cell.getValue(), SET)) changed++;
        if (!back.isEmpty()) {
            var level = player.level();
            var feet = player.blockPosition();
            int up = TrialLogic.lift(dy -> open(level, feet.above(dy)) && open(level, feet.above(dy + 1)), LIFT_MAX);
            if (up > 0) player.teleportTo(level, feet.getX() + .5, feet.getY() + up, feet.getZ() + .5, java.util.Set.of(),
                    player.getYRot(), player.getXRot(), true);
        }
        return changed;
    }

    private static boolean open(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** Where the wither is built in the pit: this far east of the body and on the pit floor. */
    private static final int WITHER_DX = 10, WITHER_DY = -2;

    /**
     * The boss_scene op: a boss fight's arena is staged on the play instance only. The wither's pit is built around
     * the body and a wither is built on its floor, with the invulnerable build-up a built one has (220 ticks: the
     * body keeps its distance until it explodes). The dragon is fought in the real End (dragonScene).
     */
    private static final int BOSS_CLEAR_RADIUS = 48;

    static Map<String, Object> bossScene(MinecraftServer server, ServerPlayer player, JsonObject request) {
        String refusal = TrialLogic.bossSceneRefusal(System.getProperty("mclab.instance"));
        if (refusal != null) throw new BodyActions.Fail(refusal);
        String name = TrialLogic.bossSceneName(request);
        if (name.equals(TrialLogic.END_ISLAND)) return dragonScene(server, player);
        leaveEnd(player);
        var level = player.level();
        var out = new LinkedHashMap<String, Object>();
        int restored = restoreScene(player);
        BlockPos feet = player.blockPosition();
        // a boss an earlier trial left alive waits where the bots respawn and kills each one as it joins
        out.put("cleared", clear(player, BOSS_CLEAR_RADIUS));
        out.put("scene", scene(player, feet, name, restored, true));
        heal(player);
        out.put("difficulty", stageDifficulty(server, "hard"));
        var type = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(request.get("boss").getAsString()));
        Entity entity = type.create(level, EntitySpawnReason.COMMAND);
        if (entity == null) throw new BodyActions.Fail("cannot_create_entity");
        var at = feet.offset(WITHER_DX, WITHER_DY, 0);
        entity.snapTo(at.getX() + .5, at.getY(), at.getZ() + .5, 0f, 0f);
        if (!level.noCollision(entity)) throw new BodyActions.Fail("no_room");
        entity.addTag(TAG);
        if (entity instanceof net.minecraft.world.entity.boss.wither.WitherBoss wither) wither.makeInvulnerable();
        level.addFreshEntity(entity);
        out.put("summoned", List.of(Map.of("type", request.get("boss").getAsString(),
                "uuid", entity.getUUID().toString(), "at", List.of(at.getX(), at.getY(), at.getZ()))));
        out.put("health", player.getHealth());
        return out;
    }

    /** A body's visit to the End for a dragon fight: where it came from, since when, and what was already done. */
    private static final class Visit {
        final net.minecraft.server.level.ServerLevel home;
        final net.minecraft.world.phys.Vec3 from;
        final long since;
        boolean called, stocked;

        Visit(net.minecraft.server.level.ServerLevel home, net.minecraft.world.phys.Vec3 from, long since) {
            this.home = home;
            this.from = from;
            this.since = since;
        }
    }

    /** How far round a pillar's top the game empties before it builds the pillar again. */
    private static final int SPIKE_REBUILD_RADIUS = 10;

    private static final Map<java.util.UUID, Visit> VISITS = new java.util.HashMap<>();

    /**
     * The dragon's fight: the End's own island, pillars, crystals, endermen and dragon; nothing is built. Asked again
     * until {@code ready}: the first call takes the body there, later ones wait for the dragon, calling a killed one
     * back the game's way (four crystals on the portal). A ready island is made whole once per visit (dragon at full
     * health, every pillar whole with its bars and crystal, none on the portal), unless another player is already fighting there.
     */
    private static Map<String, Object> dragonScene(MinecraftServer server, ServerPlayer player) {
        var end = server.getLevel(Level.END);
        if (end == null) throw new BodyActions.Fail("no_end");
        var fight = end.getDragonFight();
        if (fight == null) throw new BodyActions.Fail("no_dragon_fight");
        var visit = VISITS.get(player.getUUID());
        if (player.level() != end || visit == null) visit = arrive(server, player, end);
        var dragon = end.getDragons().stream().filter(Entity::isAlive).findFirst().orElse(null);
        String step = TrialLogic.dragonStep(dragon != null, fight.hasPreviouslyKilledDragon(),
                (int) Math.min(Integer.MAX_VALUE, server.getTickCount() - visit.since), visit.called);
        if (step.equals("respawn")) {
            callDragon(end);
            fight.tryRespawn();
            visit.called = true;
        }
        boolean ready = step.equals("ready");
        if (ready && !visit.stocked) {
            boolean shared = end.players().stream().anyMatch(other -> other != player && other.isAlive() && !other.isSpectator());
            if (!shared) {
                dragon.setHealth(dragon.getMaxHealth());
                clearPortal(end);
                if (!visit.called) rebuildPillars(end);  // the call has built them itself
            }
            heal(player);
            visit.stocked = true;
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("scene", TrialLogic.END_ISLAND);
        out.put("ready", ready);
        out.put("step", step);
        out.put("difficulty", server.getWorldData().getDifficulty().getSerializedName());
        out.put("crystals", crystals(end).size());
        if (dragon != null) out.put("summoned", List.of(Map.of("type", "minecraft:ender_dragon",
                "uuid", dragon.getUUID().toString(), "health", dragon.getHealth(),
                "at", List.of(dragon.getBlockX(), dragon.getBlockY(), dragon.getBlockZ()))));
        out.put("feet", List.of(player.getBlockX(), player.getBlockY(), player.getBlockZ()));
        out.put("health", player.getHealth());
        return out;
    }

    /** Takes the body to the island; the End's natural spawns stay on, since they are part of the fight. */
    private static Visit arrive(MinecraftServer server, ServerPlayer player, net.minecraft.server.level.ServerLevel end) {
        int[] spot = TrialLogic.islandSpot((x, z) -> {
            end.getChunk(x >> 4, z >> 4);
            return end.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        });
        if (spot == null) throw new BodyActions.Fail("no_end_island");
        restoreScene(player);
        boolean there = player.level() == end;  // a restart forgot the visit: home is the overworld
        var before = VISITS.get(player.getUUID());  // died in the End and asked again: home is still where it first came from
        var home = before != null ? before.home : there ? server.overworld() : player.level();
        var from = before != null ? before.from : there ? null : player.position();
        var visit = new Visit(home, from, server.getTickCount());
        stageDifficulty(server, "hard");
        stageNaturalSpawns(server, "on");
        player.teleportTo(end, spot[0] + .5, spot[1], spot[2] + .5, java.util.Set.of(), 108f, 0f, true);
        VISITS.put(player.getUUID(), visit);
        return visit;
    }

    /** The four crystals a player puts on the exit portal's rim to call the dragon back. */
    private static void callDragon(net.minecraft.server.level.ServerLevel end) {
        end.getChunk(0, 0);
        int y = end.getHeight(Heightmap.Types.MOTION_BLOCKING, 3, 0);
        for (int[] side : TrialLogic.emptyRims(crystals(end).stream().map(old -> new double[]{old.getX(), old.getZ()}).toList())) {
            var crystal = new net.minecraft.world.entity.boss.enderdragon.EndCrystal(end, side[0] + .5, y, side[1] + .5);
            crystal.setShowBottom(false);
            end.addFreshEntity(crystal);
        }
    }

    private static List<? extends net.minecraft.world.entity.boss.enderdragon.EndCrystal> crystals(net.minecraft.server.level.ServerLevel end) {
        return end.getEntities(net.minecraft.world.entity.EntityTypes.END_CRYSTAL, Entity::isAlive);
    }

    /** Takes away portal crystals an earlier call left over: a player's call uses all four up. */
    private static void clearPortal(net.minecraft.server.level.ServerLevel end) {
        end.getChunk(0, 0);
        for (var crystal : crystals(end)) if (TrialLogic.onRim(crystal.getX(), crystal.getZ())) crystal.discard();
    }

    /**
     * Builds every pillar again as the game does when a dragon is called back: its top emptied (an earlier fight's
     * steps, half a cage), then the pillar, its bars and its crystal placed. For a dragon that was not called.
     */
    private static void rebuildPillars(net.minecraft.server.level.ServerLevel end) {
        for (var spike : net.minecraft.world.level.levelgen.feature.EndSpikeFeature.getSpikesForLevel(end)) {
            int x = spike.getCenterX(), y = spike.getHeight(), z = spike.getCenterZ(), r = SPIKE_REBUILD_RADIUS;
            for (int cx = x - r >> 4; cx <= x + r >> 4; cx++) for (int cz = z - r >> 4; cz <= z + r >> 4; cz++) end.getChunk(cx, cz);
            end.getEntitiesOfClass(net.minecraft.world.entity.boss.enderdragon.EndCrystal.class, spike.getTopBoundingBox())
                    .forEach(Entity::discard);
            for (var pos : BlockPos.betweenClosed(x - r, y - r, z - r, x + r, y + r, z + r)) end.removeBlock(pos, false);
            new net.minecraft.world.level.levelgen.feature.EndSpikeFeature(List.of(spike), false, java.util.Optional.empty())
                    .place(end, end.getChunkSource().getGenerator(), end.getRandom(), new BlockPos(x, 45, z));
        }
    }

    /**
     * Ends a dying dragon's death at once, the game's way: the kill is written down, so the next fight's dragon is
     * called back. Cleared away or left alone in an End nobody is in, it would never count as killed.
     */
    private static void finishDragons(net.minecraft.server.level.ServerLevel end) {
        for (var dragon : List.copyOf(end.getEntities(net.minecraft.world.entity.EntityTypes.ENDER_DRAGON, BodyTrial::dying)))
            dragon.kill(end);
    }

    private static boolean dying(net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
        return TrialLogic.dragonDying(dragon.getHealth(), dragon.getPhaseManager().getCurrentPhase().getPhase()
                == net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase.DYING);
    }

    /**
     * Brings a body back from its dragon fight to where the fight took it from: out of the End, or, when it died there,
     * from the world's spawn, which can be too far from the arena to walk.
     */
    private static void leaveEnd(ServerPlayer player) {
        if (!player.isAlive()) return;  // not respawned yet: the visit is kept for the next call
        var visit = VISITS.remove(player.getUUID());
        String way = TrialLogic.homeward(player.level().dimension() == Level.END, visit != null && visit.from != null);
        if (way.equals("stay")) return;
        if (player.level() instanceof net.minecraft.server.level.ServerLevel left && left.dimension() == Level.END) finishDragons(left);
        var server = player.level().getServer();
        boolean back = way.equals("back");
        var home = back ? visit.home : server.overworld();
        var at = back ? visit.from : null;
        if (at == null) {
            home.getChunk(0, 0);
            at = new net.minecraft.world.phys.Vec3(.5, home.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0), .5);
        }
        player.teleportTo(home, at.x, at.y, at.z, java.util.Set.of(), player.getYRot(), 0f, true);
    }

    private static BlockPos atOffset(ServerPlayer player, BlockPos feet, Entity entity, TrialLogic.Summon summon,
                                     boolean surface) {
        var level = player.level();
        int x = feet.getX() + summon.dx(), z = feet.getZ() + summon.dz();
        int y = TrialLogic.summonY(surface, feet.getY(), summon.dy(),
                level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
        entity.snapTo(x + .5, y, z + .5, level.getRandom().nextFloat() * 360f, 0f);
        if (!level.noCollision(entity)) throw new BodyActions.Fail("no_room");
        return new BlockPos(x, y, z);
    }

    /**
     * The first cell of TrialLogic.ring(distance) where the mob stands on dry ground level with the body, has room,
     * and the body can see it: a trial measures the fight, not whether the guard noticed a mob behind a hill.
     */
    private static BlockPos inSight(ServerPlayer player, BlockPos feet, Entity entity, int distance) {
        var level = player.level();
        float yaw = level.getRandom().nextFloat() * 360f;
        for (int[] cell : TrialLogic.ring(distance)) {
            int x = feet.getX() + cell[0], z = feet.getZ() + cell[1];
            int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (!TrialLogic.level(feet.getY(), ground)) continue;
            var pos = new BlockPos(x, ground, z);
            if (!level.getFluidState(pos).isEmpty() || !level.getFluidState(pos.below()).isEmpty()) continue;
            entity.snapTo(x + .5, ground, z + .5, yaw, 0f);
            if (level.noCollision(entity) && player.hasLineOfSight(entity)) return pos;
        }
        throw new BodyActions.Fail("no_spot");
    }

    /**
     * Removes what an earlier trial summoned anywhere loaded (one left alive by an escape or a death
     * waits where the bot was, not where it respawns), and within the radius hostile mobs, drops
     * and projectiles. The End's own dragon stays: a dying one's kill is written down, a living one waits for its next fight.
     */
    private static int clear(ServerPlayer player, int radius) {
        if (player.level().dimension() == Level.END) finishDragons(player.level());
        var box = player.getBoundingBox().inflate(radius);
        var found = new ArrayList<Entity>();
        for (var e : player.level().getAllEntities()) {
            if (e instanceof ServerPlayer) continue;
            boolean ours = e.entityTags().contains(TAG);
            if (!ours && e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) continue;
            boolean litter = e instanceof ItemEntity || e instanceof ExperienceOrb || e instanceof Projectile;
            if (ours || (litter || e instanceof Enemy) && box.intersects(e.getBoundingBox())) found.add(e);
        }
        found.forEach(Entity::discard);  // after the walk: never discard while iterating the level
        return found.size();
    }
}
