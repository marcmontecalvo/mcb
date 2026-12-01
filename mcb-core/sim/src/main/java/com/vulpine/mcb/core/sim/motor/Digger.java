package com.vulpine.mcb.core.sim.motor;

import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.sim.physics.PlayerPhysics;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;

/**
 * Digging by holding the attack button: progress adds up each tick by the block, the tool and the footing,
 * starts over when the cell or the tool changes, and the server makes a hand wait five ticks after each break.
 */
public final class Digger {
    private static final int HIT_DELAY = 5;

    private final PlayerPhysics player;
    private final WorldView world;
    private final BlockTable blocks;
    private Cell cell;
    private String tool;
    private double progress;
    private int delay;

    public Digger(PlayerPhysics player, WorldView world, BlockTable blocks) {
        this.player = player;
        this.world = world;
        this.blocks = blocks;
    }

    /** One tick on this cell; true when it breaks now (the caller takes the block out of the world). */
    public boolean dig(Cell target, String with) {
        if (delay > 0) {
            delay--;
            return false;
        }
        if (!target.equals(cell) || !java.util.Objects.equals(tool, with)) {
            cell = target;
            tool = with;
            progress = 0;
        }
        int ticks = blocks.breakTicks(world.state(target), with, player.onGround(), player.inWater());
        if (ticks < 0) return false;
        progress += ticks == 0 ? 1 : 1.0 / ticks;
        if (progress < 1 - 1e-9) return false;
        cell = null;
        // Instant breaks are clicks, not holds: they cost no wait.
        if (ticks > 0) delay = HIT_DELAY;
        return true;
    }
}
