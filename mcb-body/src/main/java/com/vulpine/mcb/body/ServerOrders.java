package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.vulpine.mcb.core.orders.Actor;
import com.vulpine.mcb.core.orders.Authority;
import com.vulpine.mcb.core.orders.AuthorityFile;
import com.vulpine.mcb.core.orders.Commands;
import com.vulpine.mcb.core.orders.OrderDesk;
import com.vulpine.mcb.core.orders.Refused;
import com.vulpine.mcb.core.orders.World;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The companions' orders in the live game: gives the {@link OrderDesk} the bodies, their jobs, the guard, the places and the
 * teams, and lets players ({@code /mcb}), the bots' chat and the host ({@code POST /order}) at it. Who may order is
 * config/companion.json's to say ({@code -Dmcb.companion.config}). Server thread, except {@link #answer}.
 */
final class ServerOrders implements World {
    static final String CONFIG = "mcb.companion.config";
    private static final long ANSWER_S = 5;
    /** Materials to a chest, but these a player keeps on them. */
    private static final java.util.Set<String> KEEPS = java.util.Set.of("minecraft:arrow", "minecraft:spectral_arrow", "minecraft:torch",
            "minecraft:totem_of_undying", "minecraft:ender_pearl", "minecraft:wind_charge", "minecraft:firework_rocket", "minecraft:water_bucket",
            "minecraft:bucket");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final Type JSON_MAP = new TypeToken<Map<String, Object>>() { }.getType();

    private final BodyHub hub;
    private final AuthorityFile authority;
    private final OrderDesk desk;
    private final Commands commands;

    ServerOrders(BodyHub hub) {
        this.hub = hub;
        String config = System.getProperty(CONFIG);
        authority = new AuthorityFile(config == null ? null : Path.of(config));
        desk = new OrderDesk(this, SavedBuilds.of(System.getProperty(SavedBuilds.PROPERTY)), authority,
                () -> "j-" + UUID.randomUUID().toString().substring(0, 8), () -> System.currentTimeMillis() / 1000.0,
                (what, error) -> LoggerFactory.getLogger("mcb-body").error("Orders: {} failed", what, error));
        commands = new Commands(desk, this);
    }

    OrderDesk desk() { return desk; }

    Commands commands() { return commands; }

    Authority authority() { return authority.get(); }

    /** A player as who asks: {@code source} is "chat" or "command". */
    static Actor actor(String source, ServerPlayer player) {
        return new Actor(source, player.getName().getString(), player.getUUID().toString(), List.of(player.getX(), player.getY(), player.getZ()));
    }

    /**
     * One {@code POST /order {bot, intent, args?, actor, key?}} from the host: waits for the server thread and gives the
     * desk's answer as JSON. An order nobody waits for any more is not carried out.
     *
     * @throws RuntimeException when it is no order
     */
    String answer(JsonObject request) {
        String bot = request.get("bot").getAsString(), intent = request.get("intent").getAsString();
        var args = request.get("args") instanceof JsonObject given ? given : new JsonObject();
        var actor = Actor.parse(request.getAsJsonObject("actor"));
        String key = request.has("key") && !request.get("key").isJsonNull() ? request.get("key").getAsString() : null;
        var taken = new AtomicBoolean();
        var reply = new CompletableFuture<JsonObject>();
        hub.server().execute(() -> {
            if (taken.compareAndSet(false, true)) reply.complete(desk.call(actor, bot, intent, args, key));
        });
        try {
            try {
                return GSON.toJson(reply.get(ANSWER_S, TimeUnit.SECONDS));
            } catch (TimeoutException slow) {
                if (!taken.compareAndSet(false, true)) return GSON.toJson(reply.get()); // it is being carried out right now
                return "{\"ok\":false,\"error\":\"The bot is busy; try again in a moment\"}";
            }
        } catch (InterruptedException | java.util.concurrent.ExecutionException error) {
            throw new IllegalStateException(error);
        }
    }

    // ---- the bodies

    private BodyRuntime body(String bot) {
        var body = hub.companion(bot);
        if (body == null) throw Refused.away();
        return body;
    }

    private ServerPlayer player(String bot) {
        var body = hub.companion(bot);
        return body == null ? null : hub.bodyPlayer(body.bodyId());
    }

    private ServerPlayer present(String bot) {
        var player = player(bot);
        if (player == null) throw Refused.away();
        return player;
    }

    @Override public List<String> bots() { return hub.companionsHere(); }

    @Override public List<String> players() { return List.of(hub.server().getPlayerList().getPlayerNamesArray()); }

    @Override public boolean ready(String bot) {
        var body = hub.companion(bot);
        return body != null && body.ready() && hub.bodyPlayer(body.bodyId()) != null;
    }

    @Override public List<Double> position(String bot) {
        var player = player(bot);
        return player == null ? null : List.of(player.getX(), player.getY(), player.getZ());
    }

    @Override public JsonArray chests(String bot, List<Double> near, int blocks) {
        var level = present(bot).level();
        var here = net.minecraft.core.BlockPos.containing(near.get(0), near.get(1), near.get(2));
        var found = new java.util.ArrayList<net.minecraft.core.BlockPos>();
        for (int x = here.getX() - blocks >> 4; x <= here.getX() + blocks >> 4; x++) for (int z = here.getZ() - blocks >> 4; z <= here.getZ() + blocks >> 4; z++) {
            var chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) continue;
            chunk.getBlockEntities().forEach((pos, entity) -> {
                boolean chest = entity instanceof net.minecraft.world.level.block.entity.ChestBlockEntity || entity instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity
                        || entity instanceof net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
                if (chest && pos.distSqr(here) <= (double) blocks * blocks) found.add(pos.immutable());
            });
        }
        found.sort(java.util.Comparator.comparingDouble((net.minecraft.core.BlockPos pos) -> pos.distSqr(here)).thenComparing(java.util.Comparator.naturalOrder()));
        var out = new JsonArray();
        for (var pos : found.subList(0, Math.min(found.size(), BuildJobs.MAX_CHESTS))) out.add(GSON.toJsonTree(List.of(pos.getX(), pos.getY(), pos.getZ())));
        return out;
    }

    @Override public JsonArray base(String bot) {
        var base = hub.baseOf(body(bot).bodyId(), LiveWorlds.name(present(bot).level()));
        return base == null ? null : GSON.toJsonTree(List.of(base.x(), base.y(), base.z())).getAsJsonArray();
    }

    @Override public JsonObject look(String bot) {
        var body = hub.companion(bot);
        return body == null ? new JsonObject() : GSON.toJsonTree(BodyLook.of(body.snapshot())).getAsJsonObject();
    }

    @Override public void halt(String bot) {
        var body = hub.companion(bot);
        if (body != null) hub.jobs().stop(body.bodyId(), "player_stop");
    }

    // ---- its jobs

    @Override public void start(String bot, JsonObject request) {
        Map<String, Object> job = GSON.fromJson(request, JSON_MAP);
        job.put("bodies", List.of(body(bot).bodyId()));
        hub.jobs().begin(job);
    }

    @Override public void join(String bot, String id, String part) { hub.jobs().help(id, body(bot).bodyId(), part); }

    @Override public String bodyId(String bot) {
        var body = hub.companion(bot);
        return body == null ? null : body.bodyId();
    }

    @Override public JsonObject job(String id) {
        String snapshot = hub.jobs().snapshotJson(id);
        return snapshot == null ? null : JsonParser.parseString(snapshot).getAsJsonObject();
    }

    @Override public String jobOf(String bot) {
        var body = hub.companion(bot);
        return body == null ? null : hub.jobs().jobOf(body.bodyId()).orElse(null);
    }

    // ---- the guard

    @Override public Guarding guarding(String bot) {
        var body = hub.companion(bot);
        if (body == null) return new Guarding(null, false, false, 0);
        String id = body.bodyId();
        var guard = hub.guard().snapshot(id);
        return new Guarding((String) guard.get("defending"), hub.guard().sleeping(id), hub.guard().onChore(id),
                Math.round(((Number) guard.get("resting_ticks")).longValue() / 2.0) / 10.0);
    }

    @Override public void rest(String bot) { hub.guard().stop(body(bot).bodyId(), hub.server().getTickCount()); }

    @Override public JsonObject defense(String bot, JsonObject changes) {
        var body = body(bot);
        if (!changes.isEmpty()) {
            Map<String, Object> next = GSON.fromJson(changes, JSON_MAP);
            body.defend(next);
        }
        var settings = new LinkedHashMap<>(hub.guard().policy(body.bodyId()).toMap());
        settings.put("floor_hearts", ((Number) settings.get("floor_health")).doubleValue() / 2);
        return GSON.toJsonTree(settings).getAsJsonObject();
    }

    // ---- places and teams

    @Override public JsonArray places(String bot) {
        String dimension = LiveWorlds.name(present(bot).level());
        return GSON.toJsonTree(hub.places().listAll(body(bot).bodyId(), dimension).stream().map(PlaceOps::describe).toList()).getAsJsonArray();
    }

    @Override public String dimension(String name) {
        var there = hub.server().getPlayerList().getPlayerByName(name);
        return there == null ? null : LiveWorlds.name(there.level());
    }

    /** What a deposit takes when nobody names the items, less what is kept for a fight, a walk or a night. */
    @Override public Map<String, Integer> spare(String bot) {
        var player = present(bot);
        var out = new java.util.TreeMap<String, Integer>();
        var bag = player.getInventory();
        for (int slot = 0; slot < 36; slot++) {
            var stack = bag.getItem(slot);
            // one of its own kind (a name, an enchantment, a potion, a full shulker box) is nobody's plain material
            if (stack.isEmpty() || stack.isDamageableItem() || !stack.getComponentsPatch().isEmpty()) continue;
            String item = BodyGear.id(stack);
            if (KEEPS.contains(item) || item.endsWith("_bed") || com.vulpine.mcb.core.item.ItemFacts.vanilla().nutrition(item) > 0) continue;
            out.merge(item, stack.getCount(), Integer::sum);
        }
        return out;
    }

    @Override public void keep(String bot, JsonObject order) {
        hub.tender().book().order(called(bot), order == null ? null : GSON.fromJson(order, JSON_MAP));
    }

    @Override public JsonObject kept(String bot) {
        var order = hub.tender().book().order(called(bot));
        return order == null ? null : GSON.toJsonTree(order).getAsJsonObject();
    }

    /** A companion's name as the book has it, which knows only one spelling. */
    private String called(String bot) {
        var body = hub.companion(bot);
        return body == null ? bot : body.name();
    }

    @Override public boolean forget(String bot, String name) {
        String here = LiveWorlds.name(present(bot).level()), id = body(bot).bodyId();
        var place = hub.places().findAnywhere(id, here, name);
        return place != null && hub.places().remove(id, place.dimension(), name);
    }

    @Override public JsonObject remember(String bot, String name, JsonArray cell, String dimension) {
        var player = present(bot);
        var at = cell == null ? BodyRuntime.feet(player) : new Cell(cell.get(0).getAsInt(), cell.get(1).getAsInt(), cell.get(2).getAsInt());
        return GSON.toJsonTree(PlaceOps.describe(hub.places().set(body(bot).bodyId(), dimension == null ? LiveWorlds.name(player.level()) : dimension, name, at, "named"))).getAsJsonObject();
    }

    @Override public JsonObject tactic(String bot, JsonObject next, String by) {
        String name = body(bot).name();
        Map<String, Object> order = next == null ? Map.of() : GSON.fromJson(next, JSON_MAP);
        return GSON.toJsonTree(TeamOps.direct(hub.teams(), name, order, by)).getAsJsonObject();
    }

    @Override public JsonObject team(String bot) {
        return GSON.toJsonTree(hub.teams().snapshotFor(bot, hub.server().getTickCount())).getAsJsonObject();
    }

    @Override public Map<String, List<String>> teams() {
        var out = new LinkedHashMap<String, List<String>>();
        for (String team : hub.teams().names()) out.put(team, hub.teams().membersOf(team));
        return out;
    }

    @Override public void teamNote(String team, String sender, String text) {
        hub.teams().note(team, sender, text, "team");
        hub.chat().teamSaid(team, sender, text);
    }

    // ---- telling

    @Override public void speak(String bot, String text, String to) { hub.sayNow(text, to, body(bot).name()); }

    @Override public String logLevel(String bot, String next) { return body(bot).logLevel(next); }

    @Override public void emit(String type, JsonObject data) {
        var out = new LinkedHashMap<String, Object>();
        data.entrySet().stream().filter(row -> !row.getValue().isJsonNull()).forEach(row -> out.put(row.getKey(), row.getValue()));
        hub.emitShared(type, "fabric_start", out);
    }

    @Override public void news(String bot, String type, JsonObject job) { hub.chat().news(bot, type, job); }
}
