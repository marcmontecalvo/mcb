package com.vulpine.mcb.core.arena.lobby;

import java.util.List;

/** The companion bots the lobby can call for. Nothing here waits: a bot asked for shows up in {@link #rows} once it is there. */
public interface Fleet {
    /** A bot that runs or is starting; {@code failure} says why it can't get in, null while nothing went wrong. */
    record Row(String id, boolean ready, String failure) { }

    List<Row> rows();

    /** Starts a bot unless it runs already; null when it was accepted, else why not. */
    String add(String id, String name);

    /** Starts a bot again, under {@code name}; null when it was accepted, else why not. */
    String restart(String id, String name);

    void remove(String id);
}
