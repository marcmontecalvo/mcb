package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.combat.DefensePolicy;
import com.vulpine.mcb.core.companion.CompanionBook;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The hub's side of {@link CompanionKeeper}: reads what the keeper needs from the world (the world spawn, a body's stance
 * and inventory), and does what it asks (respawn, speak, emit, put gear on). The decisions are the keeper's; this holds
 * only the Minecraft calls and the file the companions' memory lives in.
 */
final class CompanionTender {
    /** Gear is checked this often: an inventory scan is cheap, but gear changes at a player's pace. */
    static final int DRESS_EVERY_TICKS = 5;

    private final BodyHub hub;
    private final MinecraftServer server;
    private final CompanionKeeper keeper;
    private final Path file;

    CompanionTender(BodyHub hub, MinecraftServer server) throws java.io.IOException {
        this.hub = hub;
        this.server = server;
        var book = new CompanionBook();
        this.file = server.getWorldPath(LevelResource.ROOT).resolve(ServerCompanions.FILE);
        ServerCompanions.load(book, file);
        ServerCompanions.watch(book, file);
        this.keeper = new CompanionKeeper(book);
    }

    void save() { ServerCompanions.save(keeper.book(), file); }

    /** The overworld's spawn block: the only spawn the Python host knew; null when the world has none there. */
    private Cell worldSpawn() {
        var data = server.overworld().getRespawnData();
        if (!data.dimension().equals(Level.OVERWORLD)) return null;
        var pos = data.pos();
        return new Cell(pos.getX(), pos.getY(), pos.getZ());
    }

    /** The spawn request with its position settled; a guard setting that is not valid refuses the spawn here. */
    JsonObject prepare(JsonObject request) {
        var out = keeper.prepare(request, worldSpawn());
        DefensePolicy.DEFAULT.with(settings(keeper.defense(out.get("name").getAsString())));
        return out;
    }

    /** The body spawned (or was replaced): its guard settings are the profile's and what was changed in play. */
    void started(BodyRuntime engine) {
        var name = engine.name();
        if (name == null) return;
        var settings = settings(keeper.defense(name));
        if (settings.isEmpty()) return;
        var guard = hub.guard();
        guard.policy(engine.bodyId(), guard.policy(engine.bodyId()).with(settings));
    }

    /** A guard setting that worked: kept for this companion's next start. */
    void defenseChanged(BodyRuntime engine, Map<String, Object> changes) {
        var name = engine.name();
        if (name == null) return;
        var numbers = new LinkedHashMap<String, Double>();
        changes.forEach((key, value) -> numbers.put(key, ((Number) value).doubleValue()));
        if (!numbers.isEmpty()) keeper.changed(name, numbers);
    }

    /** What the companions are remembered by. */
    CompanionBook book() { return keeper.book(); }

    void died(BodyRuntime engine, Cell where) {
        var name = engine.name();
        if (name != null) keeper.died(name, where);
    }

    void despawning(BodyRuntime engine) {
        var name = engine.name();
        if (name != null) keeper.despawning(name, server.getTickCount());
    }

    /** One tick of one companion's body, after the body's own tick. */
    void tick(BodyRuntime engine) {
        var name = engine.name();
        if (name == null) return;
        int tick = server.getTickCount();
        var player = engine.player();
        var stance = engine.ready() && player != null
                ? new CompanionKeeper.Stance(cellOf(player), player.getHealth(), player.onGround(), player.isInWater(), LiveWorlds.name(player.level())) : null;
        var step = keeper.observe(name, tick, engine.readyState(), worldSpawn(), stance);
        if (step.respawn() != null) respawn(engine, step.respawn());
        if (step.event() != null) {
            var data = new LinkedHashMap<>(step.event());
            hub.emit(engine, (String) data.remove("type"), "fabric_end", data);
        }
        if (step.say() != null) hub.say(step.say(), null, name);
        if (stance != null && tick % DRESS_EVERY_TICKS == 0) dress(engine, name);
    }

    private void respawn(BodyRuntime engine, CompanionKeeper.Respawn respawn) {
        try {
            // The sequence stays where the client's is, so its next request is still in order.
            engine.spawn(respawn.request(), engine.lastSequence(), System.nanoTime());
            engine.publishState();
            started(engine);
        } catch (Exception error) {
            hub.emit(engine, "companion_respawn_failed", "fabric_end", Map.of("reason",
                    String.valueOf(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage())));
        }
    }

    private void dress(BodyRuntime engine, String name) {
        var player = engine.player();
        var carried = new ArrayList<GearWatch.Row>();
        var inventory = player.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            var stack = inventory.getItem(slot);
            if (!stack.isEmpty()) carried.add(new GearWatch.Row(String.valueOf(slot), BodyGear.id(stack)));
        }
        var worn = new ArrayList<GearWatch.Row>();
        BodyGear.worn(player).forEach((slot, item) -> worn.add(new GearWatch.Row(slot, String.valueOf(item))));
        worn.add(new GearWatch.Row(GearWatch.DIMENSION, LiveWorlds.name(player.level())));
        if (!keeper.dress(name, carried, worn, engine.free())) return;
        if (!engine.dress()) keeper.dressRefused(name);
    }

    private static Cell cellOf(net.minecraft.server.level.ServerPlayer player) {
        var at = player.blockPosition();
        return new Cell(at.getX(), at.getY(), at.getZ());
    }

    private static Map<String, Object> settings(Map<String, Double> numbers) {
        return new LinkedHashMap<>(numbers);
    }
}
