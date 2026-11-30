package com.vulpine.mcb.core.world;

/** A live world that can be read and watched: what a server or simulator hands the job hub. */
public interface WorldFeed {
    WorldView world();

    /** Reports every block change in {@code box}, within one tick, until the watch is closed. */
    Watch watch(Box box, WorldChanges changes);

    /** An open watch. */
    @FunctionalInterface
    interface Watch extends AutoCloseable {
        @Override
        void close();
    }
}
