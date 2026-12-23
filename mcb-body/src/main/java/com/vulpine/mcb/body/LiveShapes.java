package com.vulpine.mcb.body;

import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.Box3;
import com.vulpine.mcb.core.reach.Face;
import com.vulpine.mcb.core.world.Cell;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * reach's {@link BlockShapes} port over the live registry, as mcb-core/reach/API.md specifies: shapes on
 * {@code EmptyBlockGetter.INSTANCE} at {@code BlockPos.ZERO} with {@code CollisionContext.empty()}, and vanilla's own
 * {@code isFaceSturdy}. Parsed states and their boxes are cached per canonical string; any thread.
 */
public final class LiveShapes implements BlockShapes {
    public static final LiveShapes INSTANCE = new LiveShapes();

    private record Shapes(BlockState state, List<Box3> collision, List<Box3> outline) { }

    private final Map<String, Shapes> cache = new ConcurrentHashMap<>();

    private LiveShapes() { }

    @Override public List<Box3> collision(String state) { return shapes(state).collision(); }

    @Override public List<Box3> outline(String state) { return shapes(state).outline(); }

    /** Flowers and the like: a ray to where one is not hits what is behind it. */
    @Override public List<Box3> outline(String state, Cell cell) {
        Shapes known = shapes(state);
        if (!known.state().hasOffsetFunction()) return known.outline();
        return boxes(known.state().getShape(EmptyBlockGetter.INSTANCE, new BlockPos(cell.x(), cell.y(), cell.z()), CollisionContext.empty()));
    }

    @Override
    public boolean sturdy(String state, Face face, Support support) {
        return shapes(state).state().isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, direction(face), supportType(support));
    }

    private Shapes shapes(String text) {
        return cache.computeIfAbsent(text, key -> {
            BlockState state = parse(key);
            var context = CollisionContext.empty();
            return new Shapes(state,
                    boxes(state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, context)),
                    boxes(state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, context)));
        });
    }

    /** @throws IllegalArgumentException {@code unknown_state: <text>} */
    static BlockState parse(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (CommandSyntaxException error) {
            throw new IllegalArgumentException("unknown_state: " + text, error);
        }
    }

    private static List<Box3> boxes(VoxelShape shape) {
        return shape.toAabbs().stream().map(b -> new Box3(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)).toList();
    }

    /** reach's faces are named as {@code Direction} serializes them. */
    static Direction direction(Face face) { return Direction.valueOf(face.name()); }

    static SupportType supportType(Support support) { return SupportType.valueOf(support.name()); }
}
