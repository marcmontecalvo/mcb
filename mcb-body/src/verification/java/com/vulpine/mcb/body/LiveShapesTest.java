package com.vulpine.mcb.body;

import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.Face;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.SupportType;

/** reach's faces and support kinds map one to one onto vanilla's (the shapes themselves need the live registry). */
public final class LiveShapesTest {
    public static void main(String[] args) {
        int checks = 0;
        for (Face face : Face.values()) {
            Direction d = LiveShapes.direction(face);
            if (d.getStepX() != face.dx || d.getStepY() != face.dy || d.getStepZ() != face.dz || !d.getSerializedName().equals(face.id()))
                throw new AssertionError(face + " maps to " + d);
            checks++;
        }
        if (Face.values().length != Direction.values().length) throw new AssertionError("every direction has a face");
        for (BlockShapes.Support support : BlockShapes.Support.values()) {
            if (LiveShapes.supportType(support) != SupportType.valueOf(support.name())) throw new AssertionError(support.name());
            checks++;
        }
        if (BlockShapes.Support.values().length != SupportType.values().length) throw new AssertionError("every support type has a kind");
        System.out.println("LiveShapesTest ok (" + (checks + 2) + " checks)");
    }
}
