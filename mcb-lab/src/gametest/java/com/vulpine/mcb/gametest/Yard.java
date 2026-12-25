package com.vulpine.mcb.gametest;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SlotItem;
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

    private Container container(Cell c) {
        return (Container) game.getLevel().getBlockEntity(game.absolutePos(pos(c)));
    }

    void fill(Cell c, List<SlotItem> slots) {
        for (SlotItem slot : slots) {
            container(c).setItem(slot.slot(), new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(slot.key())), slot.count()));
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
