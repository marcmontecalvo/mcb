package com.vulpine.mcb.core.redstone.purpose;

import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;

/** What somebody who tries a machine sees: the blocks, what lies about, and who walks or rides there. */
public record Scene(WorldView world, DropView drops, EntityView entities) {
}
