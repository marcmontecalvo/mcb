package com.vulpine.mcb.gametest;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;

/**
 * A drawing board for machines that move: it puts down what the file named by {@code MCB_BENCH} holds and writes to {@code MCB_BENCH_OUT} what
 * changes in every tick. Without the variable it does nothing. {@code scripts/bench.py} writes the one and reads the other.
 */
public final class Bench {
    private record Trial(JsonObject plan, BlockPos corner, int[] size, Map<BlockPos, String> last, Set<Integer> tnt, Map<Integer, double[]> way, JsonArray out) {}

    @GameTest(structure = "mcb-gametest:yard", maxTicks = 100_000)
    public void bench(GameTestHelper game) throws IOException {
        String file = System.getenv("MCB_BENCH");
        if (file == null) {
            game.succeed();
            return;
        }
        JsonObject plan = new Gson().fromJson(Files.readString(Path.of(file)), JsonObject.class);
        int ticks = plan.get("ticks").getAsInt();
        List<Trial> trials = new ArrayList<>();
        int at = 0;
        for (JsonElement one : plan.getAsJsonArray("trials")) {
            JsonObject trial = one.getAsJsonObject();
            int[] size = new Gson().fromJson(trial.get("size"), int[].class);
            BlockPos corner = game.absolutePos(new BlockPos(0, 8, 0)).offset(at % 16 * 64, at / 256 * 48, at / 16 % 16 * 64);
            at++;
            for (int cx = corner.getX() >> 4; cx <= corner.getX() + size[0] >> 4; cx++) for (int cz = corner.getZ() >> 4; cz <= corner.getZ() + size[2] >> 4; cz++) game.getLevel().setChunkForced(cx, cz, true);
            trials.add(new Trial(trial, corner, size, new HashMap<>(), new HashSet<>(), new HashMap<>(), new JsonArray()));
        }
        int[] now = {-40};
        game.onEachTick(() -> {
            if (now[0] == -1) for (Trial t : trials) {
                if (t.plan.has("ground")) for (BlockPos p : BlockPos.betweenClosed(t.corner, t.corner.offset(t.size[0] - 1, t.plan.get("ground").getAsInt() - 1, t.size[2] - 1))) game.getLevel().setBlock(p, parse("minecraft:stone"), 2);
                lay(game.getLevel(), t.corner, t.plan);
            }
            if (now[0] >= 0) for (Trial t : trials) {
                if (t.plan.has("then")) for (JsonElement e : t.plan.getAsJsonArray("then")) {
                    JsonArray a = e.getAsJsonArray();
                    if (a.get(0).getAsInt() == now[0]) game.getLevel().setBlock(cell(t.corner, a.get(1).getAsString()), parse(a.get(2).getAsString()), 3);
                }
                if (t.plan.has("stats")) follow(game, t, now[0] == ticks);
                else look(game, t, now[0]);
            }
            if (++now[0] > ticks) {
                JsonArray all = new JsonArray();
                for (Trial t : trials) all.add(t.out);
                try {
                    Files.writeString(Path.of(System.getenv("MCB_BENCH_OUT")), all.toString());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                game.succeed();
            }
        });
    }

    static net.minecraft.world.level.block.state.BlockState parse(String state) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, state, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException(state, e);
        }
    }

    static BlockPos cell(BlockPos corner, String at) {
        String[] c = at.split(",");
        return corner.offset(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
    }

    /** Puts everything down at once as it is drawn; nothing hears of its neighbours. */
    static void lay(ServerLevel level, BlockPos corner, JsonObject plan) {
        for (var e : plan.getAsJsonObject("blocks").entrySet()) {
            level.setBlock(cell(corner, e.getKey()), parse(e.getValue().getAsString()), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_ON_PLACE);
        }
        if (plan.has("carts")) for (JsonElement e : plan.getAsJsonArray("carts")) {
            BlockPos pos = cell(corner, e.getAsString());
            Entity cart = EntityTypes.MINECART.create(level, EntitySpawnReason.COMMAND);
            cart.setPos(pos.getX() + .5, pos.getY() + .0625, pos.getZ() + .5);
            level.addFreshEntity(cart);
        }
    }

    /** For a machine over ground: how high its TNT is thrown up again, and at the end how many blocks of each kind are left. */
    private static void follow(GameTestHelper game, Trial t, boolean last) {
        AABB box = AABB.encapsulatingFullBlocks(t.corner.offset(-20, -20, -20), t.corner.offset(t.size[0] + 20, t.size[1] + 40, t.size[2] + 20));
        for (PrimedTnt tnt : game.getLevel().getEntitiesOfClass(PrimedTnt.class, box)) {
            double[] seen = t.way.computeIfAbsent(tnt.getId(), id -> new double[] {99, 0, 0});
            seen[0] = Math.min(seen[0], tnt.getY() - t.corner.getY());
            seen[1] = Math.max(seen[1], tnt.getY() - t.corner.getY() - seen[0]);
            seen[2] = tnt.getY() - t.corner.getY();
        }
        if (!last) return;
        Map<String, Integer> left = new java.util.TreeMap<>();
        for (BlockPos p : BlockPos.betweenClosed(t.corner, t.corner.offset(t.size[0] - 1, t.size[1] - 1, t.size[2] - 1))) {
            var state = game.getLevel().getBlockState(p);
            if (!state.isAir()) left.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath() + (state.is(net.minecraft.world.level.block.Blocks.STONE) ? " " + (p.getY() - t.corner.getY()) : ""), 1, Integer::sum);
        }
        JsonObject end = new JsonObject();
        end.add("left", new Gson().toJsonTree(left));
        end.add("tnt", new Gson().toJsonTree(t.way.values()));
        t.out.add(end);
    }

    private static void look(GameTestHelper game, Trial t, int now) {
        JsonObject tick = new JsonObject();
        JsonObject changed = new JsonObject();
        for (BlockPos p : BlockPos.betweenClosed(t.corner, t.corner.offset(t.size[0] - 1, t.size[1] - 1, t.size[2] - 1))) {
            var state = game.getLevel().getBlockState(p);
            String is = state.toString();
            String was = t.last.getOrDefault(p, "Block{minecraft:air}");
            if (is.equals(was)) continue;
            t.last.put(p.immutable(), is);
            changed.addProperty((p.getX() - t.corner.getX()) + "," + (p.getY() - t.corner.getY()) + "," + (p.getZ() - t.corner.getZ()), is.replace("Block{minecraft:", "").replace("}", ""));
        }
        JsonArray entities = new JsonArray();
        AABB box = AABB.encapsulatingFullBlocks(t.corner.offset(-8, -8, -8), t.corner.offset(t.size[0] + 8, t.size[1] + 8, t.size[2] + 8));
        for (Entity e : game.getLevel().getEntities((Entity) null, box, e -> true)) {
            if (e instanceof AbstractMinecart || e instanceof PrimedTnt) {
                String at = String.format("%s#%d %.2f,%.2f,%.2f v %.2f,%.2f,%.2f%s", e instanceof PrimedTnt ? "tnt" : "cart", e.getId(), e.getX() - t.corner.getX(), e.getY() - t.corner.getY(), e.getZ() - t.corner.getZ(), e.getDeltaMovement().x, e.getDeltaMovement().y, e.getDeltaMovement().z, e.onGround() ? " ground" : "");
                entities.add(at);
                if (e instanceof PrimedTnt tnt) {
                    t.tnt.add(e.getId());
                    if (tnt.getFuse() < 60 && !t.plan.has("blast")) e.discard();
                }
            }
        }
        if (changed.size() == 0 && entities.isEmpty()) return;
        tick.addProperty("t", now);
        tick.add("set", changed);
        if (!entities.isEmpty()) tick.add("e", entities);
        tick.addProperty("tnt", t.tnt.size());
        t.out.add(tick);
    }
}
