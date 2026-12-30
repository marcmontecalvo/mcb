package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * hatch op: a spawn egg used on the floor of a cell, as a creative player does it, and then what the animal is given: the
 * dye of a sheep, the bone or the fish one is tamed with. The game decides its looks (a horse's coat, a cow's climate).
 */
final class BodyHatch {
    /** Taming works one time in three. */
    private static final int BONES = 40;
    /** How far from the cell the game may put it. */
    private static final double NEAR = 2;

    private BodyHatch() {}

    static Map<String, Object> run(ServerPlayer player, JsonObject request) {
        var at = request.getAsJsonArray("pos");
        var spot = new BlockPos(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
        String type = request.get("type").getAsString();
        BodyBuild.checkArenaUse(player, spot);
        BodyBuild.checkPermission(player, spot);
        StrikeSlot.unholdScaffold(player);
        var hit = floor(player, spot); // no_support_face / out_of_reach / no_line_of_sight
        var before = new HashSet<UUID>();
        near(player, spot, type).forEach(e -> before.add(e.getUUID()));
        try {
            BodyFill.hand(player, type + "_spawn_egg", 0); // missing_item
        } catch (IllegalArgumentException unknown) { throw new BodyActions.Fail("no_egg"); }
        aim(player, hit.getLocation());
        // sneaking, or a hopper or a chest under it would open instead
        boolean sneaks = player.isShiftKeyDown();
        player.setShiftKeyDown(true);
        try {
            player.gameMode.useItemOn(player, player.level(), player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
        } finally {
            player.setShiftKeyDown(sneaks);
        }
        Entity animal = near(player, spot, type).stream().filter(e -> !before.contains(e.getUUID())).findFirst()
                .orElseThrow(() -> new BodyActions.Fail("no_effect"));
        boolean given = !request.has("item") || give(player, animal, request.get("item").getAsString());
        var out = new LinkedHashMap<String, Object>();
        out.put("pos", List.of(spot.getX(), spot.getY(), spot.getZ()));
        out.put("entity", animal.getUUID().toString());
        out.put("type", type);
        out.put("given", given);
        return out;
    }

    /** The top of what the animal is to stand on: the block below, or what is low in the cell itself (a slab, a carpet). */
    private static BlockHitResult floor(ServerPlayer player, BlockPos spot) {
        var own = player.level().getBlockState(spot);
        BlockPos floor = BodyFixture.opensToFloor(player, spot, own) ? spot.below() : spot;
        if (player.level().getBlockState(floor).isAir()) throw new BodyActions.Fail("no_support_face");
        int[] stats = new int[2];
        var eye = player.getEyePosition();
        return BodyBuild.hits(player, floor, List.of(Direction.UP), true, stats).stream()
                .min(java.util.Comparator.comparingDouble(h -> h.getLocation().distanceToSqr(eye)))
                .orElseThrow(() -> new BodyActions.Fail(stats[0] > 0 ? "no_line_of_sight" : "out_of_reach"));
    }

    private static List<Entity> near(ServerPlayer player, BlockPos spot, String type) {
        return player.level().getEntitiesOfClass(Entity.class, new AABB(spot).inflate(NEAR),
                e -> e.isAlive() && BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(type));
    }

    private static boolean give(ServerPlayer player, Entity animal, String item) {
        for (int i = 0; i < BONES && !given(animal, item); i++) {
            BodyFill.hand(player, item, 0);
            if (!player.isWithinEntityInteractionRange(animal, 0)) return false;
            var middle = animal.getBoundingBox().getCenter();
            aim(player, middle);
            player.interactOn(animal, InteractionHand.MAIN_HAND, middle.subtract(animal.position()));
        }
        return given(animal, item);
    }

    private static boolean given(Entity animal, String item) {
        return animal instanceof Sheep sheep ? dye(sheep).equals(item) : animal instanceof TamableAnimal pet && pet.isTame();
    }

    /** The dye that gives a sheep the color it has. */
    static String dye(Sheep sheep) {
        return "minecraft:" + sheep.getColor().getName() + "_dye";
    }

    private static void aim(ServerPlayer player, net.minecraft.world.phys.Vec3 at) {
        var eye = player.getEyePosition();
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
    }
}
