package com.vulpine.mcb.body;

import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the live body reads of the observation's rows: an inventory row's potion and effects, an effect's wire row, a velocity. */
public final class LiveObservationTest {
    private static int checks;
    private static void check(boolean yes, String label) { checks++; if (!yes) throw new AssertionError(label); }

    public static void main(String[] args) {
        // the wire's effect rows: {id, amplifier, duration}, duration -1 for infinite
        var rows = List.<Map<String, Object>>of(
                Map.of("id", "minecraft:instant_health", "amplifier", 1, "duration", 1),
                Map.of("id", "minecraft:regeneration", "amplifier", 0, "duration", -1));
        var effects = LiveBody.effects(rows);
        check(effects.size() == 2, "both effects read");
        check(effects.get(0).equals(new Vitals.Effect("minecraft:instant_health", 1, 1)), "instant health read");
        check(effects.get(1).ticksLeft() == -1 && effects.get(1).lasts(100000), "an infinite effect lasts");

        // an inventory row as BodyPotion.describe writes it
        var row = new LinkedHashMap<String, Object>();
        row.put("potion", "minecraft:strong_healing");
        row.put("effects", rows);
        Inventory.Stack potion = LiveBody.stack(7, "minecraft:splash_potion", 3, row);
        check(potion.slot() == 7 && potion.count() == 3, "slot and count kept");
        check("minecraft:strong_healing".equals(potion.potion()), "potion id read");
        check(potion.effects().equals(effects), "its effects read");

        // a food row has neither
        Inventory.Stack bread = LiveBody.stack(2, "minecraft:bread", 12, new LinkedHashMap<>());
        check(bread.potion() == null && bread.effects().isEmpty(), "a plain stack carries no potion");

        // a potion naming no potion (custom effects only) has the effects, no id
        var custom = new LinkedHashMap<String, Object>();
        custom.put("effects", rows.subList(0, 1));
        Inventory.Stack odd = LiveBody.stack(0, "minecraft:potion", 1, custom);
        check(odd.potion() == null && odd.effects().size() == 1, "effects without a potion id");

        // a mob's movement: blocks a tick to blocks a second
        Entity.Velocity v = LiveEntities.perSecond(new net.minecraft.world.phys.Vec3(0.1, -0.05, 0.25));
        check(Math.abs(v.x() - 2.0) < 1e-9 && Math.abs(v.y() + 1.0) < 1e-9 && Math.abs(v.z() - 5.0) < 1e-9, "velocity per second");

        // item remaining lifetime from MC ItemEntity.age and server despawn setting
        check(LiveEntities.remainingTicks(0, DropView.VANILLA_DESPAWN) == 6000, "fresh vanilla drop");
        check(LiveEntities.remainingTicks(4800, DropView.VANILLA_DESPAWN) == 1200, "pre-aged drop");
        check(LiveEntities.remainingTicks(-6000, DropView.VANILLA_DESPAWN) == 12000, "extended lifetime drop");
        check(LiveEntities.remainingTicks(Short.MIN_VALUE, DropView.VANILLA_DESPAWN) == Drop.UNLIMITED_LIFETIME, "infinite age drop");
        check(LiveEntities.remainingTicks(100, DropView.NEVER_DESPAWN) == Drop.UNLIMITED_LIFETIME, "never-despawn server");
        check(LiveEntities.remainingTicks(500, 1200) == 700, "custom 1-min server despawn");

        System.out.println("LiveObservationTest ok (" + checks + " checks)");
    }
}
