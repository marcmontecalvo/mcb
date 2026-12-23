package com.vulpine.mcb.core.world;

/** A live world that can be read and watched: what a server or simulator hands the job hub. */
public interface WorldFeed {
    /** The id of the dimension the world is, {@code minecraft:overworld}. */
    String dimension();

    WorldView world();

    /** Everything alive in it, our bodies included. */
    EntityView entities();

    /** What lies on its ground. */
    DropView drops();

    /** Where its blocks of a kind are. */
    WorldScan scan();

    /** Reports every block change in {@code box}, within one tick, until the watch is closed. */
    Watch watch(Box box, WorldChanges changes);

    /** Keeps the chunks of {@code box} loaded, far from every player too, until it is closed. A world that is always there does nothing. */
    default Watch hold(Box box) {
        return () -> { };
    }

    /** An open watch, or a hold. */
    @FunctionalInterface
    interface Watch extends AutoCloseable {
        @Override
        void close();
    }
}
