package com.vulpine.mcb.body;

import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A blockstate's canonical text ({@code com.vulpine.mcb.core.world.BlockState#canonical}: namespaced, properties sorted
 * by name), rendered once per state object. The game keeps one object per state, so the cache is bounded by the number
 * of states (about 30,000) and a lookup costs one hash probe: reading a cell or reporting a change never re-renders.
 * Concurrent because chunk writes may come from a worker thread; the server thread is the usual caller.
 */
final class StateText {
    private StateText() {}

    private static final Map<BlockState, String> CACHE = new ConcurrentHashMap<>();

    static String of(BlockState state) {
        String text = CACHE.get(state);
        if (text == null) {
            text = BodyBuild.render(state);
            CACHE.put(state, text);
        }
        return text;
    }
}
