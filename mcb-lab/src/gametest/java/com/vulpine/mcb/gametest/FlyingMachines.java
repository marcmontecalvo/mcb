package com.vulpine.mcb.gametest;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** The machines that dig a perimeter (docs/REDSTONE.md, "The world eater"), as {@code scripts/draw-flying-machines.py} writes them down. */
public final class FlyingMachines {
    private static final int LANES = 3, LENGTH = 24, WAY = 10 * LENGTH;

    private static JsonObject laid(GameTestHelper game, String name) {
        try (var in = new InputStreamReader(FlyingMachines.class.getResourceAsStream("/flying/" + name + ".json"), StandardCharsets.UTF_8)) {
            JsonObject machine = new Gson().fromJson(in, JsonObject.class);
            BlockPos corner = game.absolutePos(BlockPos.ZERO);
            game.runAfterDelay(5, () -> Bench.lay(game.getLevel(), corner, machine));
            for (JsonElement e : machine.getAsJsonArray("then")) {
                var step = e.getAsJsonArray();
                game.runAfterDelay(10 + step.get(0).getAsInt(), () -> game.getLevel().setBlock(Bench.cell(corner, step.get(1).getAsString()), Bench.parse(step.get(2).getAsString()), 3));
            }
            return machine;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static AABB all(GameTestHelper game) {
        return AABB.encapsulatingFullBlocks(game.absolutePos(new BlockPos(-4, -8, -4)), game.absolutePos(new BlockPos(68, 24, 68)));
    }

    /** There and back twice: every lane keeps its TNT and drops nearly one for every block it flies. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 1_400)
    public void worldEater(GameTestHelper game) {
        laid(game, "world_eater");
        Set<Integer> dropped = new HashSet<>(), turned = new HashSet<>();
        game.onEachTick(() -> {
            for (PrimedTnt tnt : game.getLevel().getEntitiesOfClass(PrimedTnt.class, all(game))) {
                dropped.add(tnt.getId());
                if (tnt.getFuse() < 40) tnt.discard();
            }
            for (Minecart cart : game.getLevel().getEntitiesOfClass(Minecart.class, all(game))) {
                double x = game.relativeVec(cart.position()).x;
                long tick = game.getTick();
                if (tick > WAY - 40 && tick < WAY + 80 && x > LENGTH - 2) turned.add(cart.getId());
                if (tick > 2 * WAY - 40 && tick < 2 * WAY + 160 && x < 14) turned.add(-cart.getId());
            }
        });
        game.runAfterDelay(4 * WAY + 200, () -> {
            var carts = game.getLevel().getEntitiesOfClass(Minecart.class, all(game));
            int least = LANES * 4 * (LENGTH - 3);
            carts.forEach(cart -> cart.discard());
            game.assertTrue(carts.size() == 2 * LANES, "there are " + carts.size() + " minecarts");
            game.assertTrue(turned.size() == 4 * LANES, "not every section came to both ends: " + turned.size());
            game.assertTrue(dropped.size() >= least, "only " + dropped.size() + " TNT, not " + least);
            game.succeed();
        });
    }

    /** One way over a pond: no water is left behind them. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 600)
    public void wiper(GameTestHelper game) {
        laid(game, "wiper");
        game.runAfterDelay(460, () -> {
            List<BlockPos> wet = IntStream.range(7, 36).boxed()
                .flatMap(x -> IntStream.range(0, 26).mapToObj(z -> new BlockPos(x, 1, z)))
                .filter(p -> !game.getBlockState(p).getFluidState().isEmpty()).toList();
            game.assertTrue(game.getBlockState(new BlockPos(7, 0, 5)).is(Blocks.STONE), "the ground is gone");
            game.assertTrue(wet.isEmpty(), "water is left at " + wet);
            game.succeed();
        });
    }
}
