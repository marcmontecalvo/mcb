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
        thereAndBack(game, "world_eater", LANES * 4 * (LENGTH - 3));
    }

    /** Water that runs past a lane sets its TNT off. It must still turn round then, and not push the turning place away. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 1_400)
    public void withoutTnt(GameTestHelper game) {
        thereAndBack(game, "without_tnt", 0);
    }

    private static void thereAndBack(GameTestHelper game, String name, int least) {
        laid(game, name);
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
            carts.forEach(cart -> cart.discard());
            game.assertTrue(carts.size() == 2 * LANES, "there are " + carts.size() + " minecarts");
            game.assertTrue(turned.size() == 4 * LANES, "not every section came to both ends: " + turned.size());
            game.assertTrue(dropped.size() >= least, "only " + dropped.size() + " TNT, not " + least);
            game.succeed();
        });
    }

    /** One way over a pond two deep and 25 wide: its upper layer is gone, and does not come back from the lower one. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 800)
    public void wiper(GameTestHelper game) {
        laid(game, "wiper");
        game.runAfterDelay(600, () -> {
            List<BlockPos> upper = IntStream.range(8, 36).boxed().flatMap(x -> IntStream.rangeClosed(1, 25).mapToObj(z -> new BlockPos(x, 2, z))).toList();
            List<BlockPos> wet = upper.stream().filter(p -> !game.getBlockState(p).getFluidState().isEmpty()).toList();
            game.assertTrue(wet.isEmpty(), "water is left at " + wet);
            game.assertTrue(upper.stream().allMatch(p -> game.getBlockState(p.below()).getFluidState().isSource()), "the lower layer is not whole");
            game.succeed();
        });
    }

    /** Wipers whose engines start on an uneven bank take the upper layer in front of their bars up to the last column, and what is behind does not spread again. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 800)
    public void wiperFromTheBank(GameTestHelper game) {
        laid(game, "wader");
        game.runAfterDelay(600, () -> {
            List<BlockPos> upper = IntStream.rangeClosed(6, 35).boxed().flatMap(x -> IntStream.rangeClosed(1, 25).mapToObj(z -> new BlockPos(x, 2, z))).toList();
            List<BlockPos> springs = upper.stream().filter(p -> game.getBlockState(p).getFluidState().isSource()).toList();
            game.assertTrue(springs.isEmpty(), "springs are left at " + springs);
            game.assertTrue(upper.stream().allMatch(p -> game.getBlockState(p.below()).getFluidState().isSource()), "the lower layer is not whole");
            game.succeed();
        });
    }

    /** Water that changes in front of a wiper before its start would send it backwards, out of the hole, if no block stood behind it. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 400)
    public void wiperOnlyFliesForward(GameTestHelper game) {
        laid(game, "startled");
        game.runAfterDelay(200, () -> {
            List<BlockPos> slime = BlockPos.betweenClosedStream(0, 3, 0, 63, 3, 20).map(BlockPos::immutable).filter(p -> game.getBlockState(p).is(net.minecraft.world.level.block.Blocks.SLIME_BLOCK)).toList();
            game.assertTrue(!slime.isEmpty() && slime.stream().allMatch(p -> p.getX() > 30), "the wiper is at " + slime);
            game.succeed();
        });
    }

    /** A wiper of slime flies past one of honey that stands beside its way. Two of slime take hold of each other there, and both jam. */
    @GameTest(structure = "mcb-gametest:yard", maxTicks = 600)
    public void wiperGetsPastAnother(GameTestHelper game) {
        laid(game, "passing");
        game.runAfterDelay(500, () -> {
            List<BlockPos> slime = BlockPos.betweenClosedStream(0, 3, 0, 63, 3, 20).map(BlockPos::immutable).filter(p -> game.getBlockState(p).is(net.minecraft.world.level.block.Blocks.SLIME_BLOCK)).toList();
            game.assertTrue(!slime.isEmpty() && slime.stream().allMatch(p -> p.getX() > 38), "the wiper is at " + slime);
            game.succeed();
        });
    }
}
