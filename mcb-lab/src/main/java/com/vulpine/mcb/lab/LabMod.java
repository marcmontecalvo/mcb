package com.vulpine.mcb.lab;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * mcb-lab entry: builds the lab world at {@code -Dmclab.origin}, then serves the lab bridge.
 * Independent of mcb-body; loaded only on the lab server.
 */
public final class LabMod implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("mcb-lab");
    private LabRuntime bridge;

    @Override
    public void onInitialize() {
        // Read before the world loads: a lab server without an origin fails at start, not on first use.
        int[] origin = LabWorld.origin(System.getProperty("mclab.origin"));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                // The world is built before the bridge accepts a request, so no spawn can race it.
                boolean built = LabWorld.ensure(server, origin);
                LOG.info("MCB lab world at {},{},{}: {}", origin[0], origin[1], origin[2], built ? "built" : "already built");
                bridge = new LabRuntime(server, LabWorld.fixture(origin));
            } catch (IOException error) { throw new IllegalStateException("Cannot start the lab", error); }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> { if (bridge != null) bridge.preTick(); });
        ServerTickEvents.END_SERVER_TICK.register(server -> { if (bridge != null) bridge.postTick(); });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { if (bridge != null) bridge.close(); });
        LOG.info("MCB lab loaded: lab world, natural sessions, kits and scoring for any named player");
    }
}
