package com.vulpine.mcb.body;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.AreaEffectCloud;

import java.util.ArrayList;
import java.util.List;

/** The clouds near a player that would hurt it: dragon's breath, lingering potions of harming or poison. */
final class BodyClouds {
    private static final double REACH = 12;  // past the widest breath cloud, so its neighbours are seen too

    private BodyClouds() {}

    static List<CloudLogic.Cloud> harmful(ServerPlayer player) {
        var clouds = new ArrayList<CloudLogic.Cloud>();
        for (var cloud : player.level().getEntitiesOfClass(AreaEffectCloud.class,
                player.getBoundingBox().inflate(REACH, 3, REACH))) {
            if (cloud.isAlive() && harms(cloud))
                clouds.add(new CloudLogic.Cloud(cloud.getX(), cloud.getY(), cloud.getZ(), cloud.getRadius()));
        }
        return clouds;
    }

    private static boolean harms(AreaEffectCloud cloud) {
        var contents = cloud.get(DataComponents.POTION_CONTENTS);
        if (contents == null) return false;
        for (var effect : contents.getAllEffects())
            if (!effect.getEffect().value().isBeneficial()) return true;
        return false;
    }
}
