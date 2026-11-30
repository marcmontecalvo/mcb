package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Every block change inside a watched box, whoever made it. The hook is {@code LevelChunk.setBlockState}
 * ({@code BlockChangeMixin}): every change to a loaded chunk passes there (a player or body, a command, water and
 * lava, falling blocks, pistons, explosions, block ticks), and it returns null when nothing changed, so only real
 * changes are seen. A change is recorded where it happens and delivered by {@link #flush} at the start of the next
 * server tick, before the jobs tick: within one tick, and never inside the game's own block update, where a listener
 * that edited the world would re-enter it.
 *
 * <p>Cost: with nothing watched, one volatile read per block change. With watches, a level and box test per watch
 * and, inside a box, one cached state-text lookup per side ({@link StateText}).
 */
public final class WorldWatch {
    private WorldWatch() {}

    private record Change(Cell cell, String oldState, String newState) {}

    /** One watched box; {@link #close} stops it (pending changes are dropped). */
    static final class Subscription implements WorldFeed.Watch {
        private final Level level;
        private final int x0, y0, z0, x1, y1, z1;
        private final WorldChanges sink;
        private final List<Change> pending = new ArrayList<>();
        private volatile boolean closed;

        private Subscription(Level level, Box box, WorldChanges sink) {
            this.level = level;
            this.x0 = box.min().x(); this.y0 = box.min().y(); this.z0 = box.min().z();
            this.x1 = box.max().x(); this.y1 = box.max().y(); this.z1 = box.max().z();
            this.sink = sink;
        }

        private boolean contains(int x, int y, int z) {
            return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
        }

        @Override public void close() {
            closed = true;
            WATCHES.remove(this);
        }
    }

    private static final CopyOnWriteArrayList<Subscription> WATCHES = new CopyOnWriteArrayList<>();

    static Subscription watch(Level level, Box box, WorldChanges sink) {
        var subscription = new Subscription(level, box, sink);
        WATCHES.add(subscription);
        return subscription;
    }

    /** From the mixin, after {@code chunk.setBlockState(pos, ...)} replaced {@code old}. */
    public static void changed(LevelChunk chunk, BlockPos pos, BlockState old) {
        if (WATCHES.isEmpty()) return;
        var level = chunk.getLevel();
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        Change change = null;
        for (var watch : WATCHES) {
            if (watch.level != level || !watch.contains(x, y, z)) continue;
            if (change == null) {
                // Re-read rather than trust the argument: the new block's onPlace may already have replaced it.
                var now = chunk.getBlockState(pos);
                if (now == old) return;
                change = new Change(new Cell(x, y, z), StateText.of(old), StateText.of(now));
            }
            synchronized (watch.pending) { watch.pending.add(change); }
        }
    }

    /** Delivers what changed since the last flush, in the order it happened; server thread. */
    static void flush() {
        for (var watch : WATCHES) {
            List<Change> batch;
            synchronized (watch.pending) {
                if (watch.pending.isEmpty()) continue;
                batch = List.copyOf(watch.pending);
                watch.pending.clear();
            }
            for (var change : batch) {
                if (watch.closed) break;
                watch.sink.onChange(change.cell(), change.oldState(), change.newState());
            }
        }
    }

    /** The server stops: nothing is watched any more. */
    static void clear() {
        for (var watch : WATCHES) watch.closed = true;
        WATCHES.clear();
    }

    static int watching() { return WATCHES.size(); }
}
