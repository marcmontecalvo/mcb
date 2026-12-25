package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.redstone.purpose.Proof;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;

/** The piece of world one GameTest has, seen as mcb-core sees a world. Cells count from the corner of the test's structure. */
final class Yard implements WorldView, DropView {
    private final GameTestHelper game;

    Yard(GameTestHelper game) {
        this.game = game;
    }

    static BlockPos pos(Cell c) {
        return new BlockPos(c.x(), c.y(), c.z());
    }

    @Override
    public String state(Cell c) {
        var state = game.getBlockState(pos(c));
        String properties = state.getProperties().stream().map(p -> p.getName() + "=" + value(state, p)).sorted().collect(Collectors.joining(","));
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return BlockState.canonical(properties.isEmpty() ? name : name + "[" + properties + "]");
    }

    private static <T extends Comparable<T>> String value(net.minecraft.world.level.block.state.BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    @Override
    public List<Drop> near(double x, double y, double z, double radius) {
        var middle = game.absoluteVec(new net.minecraft.world.phys.Vec3(x, y, z));
        List<Drop> out = new ArrayList<>();
        for (ItemEntity item : game.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(middle, 2 * radius, 2 * radius, 2 * radius))) {
            var at = game.relativeVec(item.position());
            if (item.position().distanceTo(middle) <= radius) {
                out.add(new Drop(item.getStringUUID(), BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString(), item.getItem().getCount(), at.x, at.y, at.z));
            }
        }
        return out;
    }

    /** Puts one block down as a player's click does: it takes its shape from what is round it, and they hear of it. */
    void put(Cell c, String state) {
        try {
            var parsed = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, state, false).blockState();
            // the halves of a door go down in one click: the first must not look for the second yet
            boolean half = parsed.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF);
            game.setBlock(pos(c), half ? parsed : Block.updateFromNeighbourShapes(parsed, game.getLevel(), game.absolutePos(pos(c))));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException(state, e);
        }
    }

    /** What stands in a box round the test, for the message of a test that fails: one row of blocks a line, air left out. */
    String drawn(Cell low, Cell high) {
        StringBuilder out = new StringBuilder();
        for (int y = high.y(); y >= low.y(); y--) for (int z = low.z(); z <= high.z(); z++) for (int x = low.x(); x <= high.x(); x++) {
            String state = state(new Cell(x, y, z));
            if (!BlockState.isAir(state)) out.append('\n').append(x).append(',').append(y).append(',').append(z).append(' ').append(state);
        }
        return out.toString();
    }

    /** Builds a template from the bottom up, what stands or hangs on another block after the rest of its layer or of the one over it, and fills what holds something. */
    void build(Template template) {
        Map<Cell, String> cells = template.cells();
        var facts = GamePack.vanilla().blocks();
        List<Cell> order = new ArrayList<>(template.blocks());
        order.sort(Comparator.comparingInt((Cell c) -> cells.get(c).contains("face=ceiling") ? c.y() + 1 : c.y()).thenComparing(c -> facts.of(BlockState.name(cells.get(c))).needsSupport() != null));
        for (Cell c : order) put(c, cells.get(c));
        template.data().forEach((c, data) -> fill(c, data.slots()));
    }

    /**
     * Puts down everything at once and just as it is drawn, as if it had stood there all along: nothing hears of its neighbours, so that a machine that
     * was caught in the middle of something stands as it did. It stands on stone.
     */
    void paste(Template template) {
        Map<Cell, String> cells = template.cells();
        var bounds = template.bounds();
        for (int x = bounds.min().x(); x <= bounds.max().x(); x++) for (int z = bounds.min().z(); z <= bounds.max().z(); z++) put(new Cell(x, bounds.min().y() - 1, z), "minecraft:smooth_stone");
        try {
            for (Cell c : template.blocks()) {
                var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, cells.get(c), false).blockState();
                game.getLevel().setBlock(game.absolutePos(pos(c)), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_ON_PLACE);
            }
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException(e);
        }
        template.data().forEach((c, data) -> {
            if (game.getLevel().getBlockEntity(game.absolutePos(pos(c))) instanceof Container) fill(c, data.slots());
        });
    }

    /** What grows gets one of its rare ticks. */
    void grow(java.util.Collection<Cell> cells) {
        for (Cell c : cells) for (int up = 0; up < 3; up++) {
            String is = state(c.offset(0, up, 0));
            if (up == 0 && !is.contains("sugar_cane") && !is.contains("kelp")) break;
            if (is.contains("sugar_cane") || is.contains("kelp")) game.randomTick(pos(c.offset(0, up, 0)));
        }
    }

    boolean holds(Cell c) {
        return game.getLevel().getBlockEntity(game.absolutePos(pos(c))) instanceof Container;
    }

    /** Does what somebody who tries a machine is asked to, and gives what is in the block after it. */
    List<SlotItem> act(Proof.Turn turn) {
        Cell c = turn.cell();
        switch (turn.act()) {
            case USE -> {
                game.useBlock(pos(c));
                return List.of();
            }
            case THROW -> {
                var at = game.absoluteVec(new net.minecraft.world.phys.Vec3(c.x() + .5, c.y() + .5, c.z() + .5));
                turn.items().forEach((item, n) -> game.getLevel().addFreshEntity(new ItemEntity(game.getLevel(), at.x, at.y, at.z, stack(item, n), 0, 0, 0)));
                return List.of();
            }
            case PUT -> turn.items().forEach((item, n) -> {
                Container into = container(c);
                int free = 0;
                while (!into.getItem(free).isEmpty()) free++;
                into.setItem(free, stack(item, n));
            });
            case TAKE -> turn.items().forEach((item, n) -> {
                int left = n;
                for (ItemStack stack : container(c)) {
                    if (left == 0 || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(item)) continue;
                    int some = Math.min(left, stack.getCount());
                    stack.shrink(some);
                    left -= some;
                }
                container(c).setChanged();
            });
            case LOOK -> { }
        }
        List<SlotItem> out = new ArrayList<>();
        Container box = container(c);
        for (int i = 0; i < box.getContainerSize(); i++) {
            ItemStack stack = box.getItem(i);
            if (!stack.isEmpty()) out.add(new SlotItem(i, BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount()));
        }
        return out;
    }

    private static ItemStack stack(String item, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(item)), count);
    }

    /** Both halves of a double chest. */
    private Container container(Cell c) {
        BlockPos at = game.absolutePos(pos(c));
        var state = game.getLevel().getBlockState(at);
        if (state.getBlock() instanceof ChestBlock chest) return ChestBlock.getContainer(chest, state, game.getLevel(), at, true);
        return (Container) game.getLevel().getBlockEntity(at);
    }

    void fill(Cell c, List<SlotItem> slots) {
        for (SlotItem slot : slots) {
            String key = slot.key().contains("{") ? slot.key().substring(0, slot.key().indexOf('{')) : slot.key();
            ((Container) game.getLevel().getBlockEntity(game.absolutePos(pos(c)))).setItem(slot.slot(), new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(key)), slot.count()));
        }
    }

    /** What is in it, by item. */
    Map<String, Integer> inside(Cell c) {
        Map<String, Integer> out = new TreeMap<>();
        for (ItemStack stack : container(c)) {
            if (!stack.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return out;
    }
}
