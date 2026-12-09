package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Function;

/** A level's living things and the items lying in it, as mcb-core reads them. Server thread only. */
final class LiveEntities {
    private final ServerLevel level;
    /** Which body a player is, null for a real player. */
    private final Function<ServerPlayer, String> bodyIdOf;

    LiveEntities(ServerLevel level, Function<ServerPlayer, String> bodyIdOf) {
        this.level = level;
        this.bodyIdOf = bodyIdOf;
    }

    /** Everything alive within radius, sorted by uuid; {@code self} (may be null) left out. */
    List<Entity> near(double x, double y, double z, double radius, LivingEntity self) {
        var out = new ArrayList<Entity>();
        for (var e : level.getEntitiesOfClass(LivingEntity.class, box(x, y, z, radius),
                e -> e.isAlive() && e != self && e.distanceToSqr(x, y, z) <= radius * radius)) {
            String bodyId = e instanceof ServerPlayer sp ? bodyIdOf.apply(sp) : null;
            out.add(new Entity(e.getUUID().toString(), BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString(),
                    e.getX(), e.getY(), e.getZ(), e.getBbWidth(), e.getBbHeight(), bodyId,
                    e instanceof Player && bodyId == null, e.hasCustomName(), traits(e), velocity(e)));
        }
        out.sort(Comparator.comparing(Entity::uuid));
        return out;
    }

    /** Blocks a second: the game's known movement is blocks a tick. */
    private static Entity.Velocity velocity(LivingEntity e) {
        return perSecond(e.getKnownMovement());
    }

    static Entity.Velocity perSecond(net.minecraft.world.phys.Vec3 perTick) {
        return new Entity.Velocity(perTick.x * 20, perTick.y * 20, perTick.z * 20);
    }

    private static TreeSet<String> traits(LivingEntity e) {
        var traits = new TreeSet<String>();
        if (e.isBaby()) traits.add(Entity.BABY);
        if (e instanceof TamableAnimal animal && animal.isTame()) traits.add(Entity.TAMED);
        if (e instanceof Shearable animal && animal.readyForShearing()) traits.add(Entity.SHEARABLE);
        return traits;
    }

    /** Server-configured item entity despawn time in ticks (vanilla 26.3 hardcodes 6000). */
    int despawnTicks() {
        return DropView.VANILLA_DESPAWN;
    }

    /** Remaining ticks before an ItemEntity with {@code age} despawns, or {@link Drop#UNLIMITED_LIFETIME}. */
    static int remainingTicks(int age, int despawnTicks) {
        if (age == Short.MIN_VALUE || despawnTicks <= 0 || despawnTicks == DropView.NEVER_DESPAWN) {
            return Drop.UNLIMITED_LIFETIME;
        }
        return Math.max(0, despawnTicks - age);
    }

    /** Items lying within radius, sorted by uuid. */
    List<Drop> drops(double x, double y, double z, double radius) {
        int despawn = despawnTicks();
        var out = new ArrayList<Drop>();
        for (var e : level.getEntitiesOfClass(ItemEntity.class, box(x, y, z, radius),
                e -> e.isAlive() && !e.getItem().isEmpty() && e.distanceToSqr(x, y, z) <= radius * radius)) {
            out.add(new Drop(e.getUUID().toString(), BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString(),
                    e.getItem().getCount(), e.getX(), e.getY(), e.getZ(), e.onGround(),
                    remainingTicks(e.getAge(), despawn)));
        }
        out.sort(Comparator.comparing(Drop::uuid));
        return out;
    }

    private static AABB box(double x, double y, double z, double radius) {
        return new AABB(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
    }
}
