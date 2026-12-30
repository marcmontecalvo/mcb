package com.vulpine.mcb.body;

import java.util.List;

/** GearWatch: when the body dresses itself (the rule the Python host's companion_gear and Session._dress had). */
public final class GearWatchTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static GearWatch.Row row(String slot, String item) { return new GearWatch.Row(slot, "minecraft:" + item); }

    public static void main(String[] args) {
        // what counts as gear: a shield and the four armor pieces, nothing else
        check(GearWatch.gear("minecraft:shield"), "shield");
        check(GearWatch.gear("minecraft:iron_helmet") && GearWatch.gear("minecraft:netherite_boots"), "armor");
        check(GearWatch.gear("minecraft:diamond_chestplate") && GearWatch.gear("minecraft:leather_leggings"), "armor 2");
        check(!GearWatch.gear("minecraft:stick") && !GearWatch.gear("minecraft:elytra") && !GearWatch.gear("minecraft:turtle_helmet_x"),
                "not gear");

        // nothing carried to put on: never due, even with gear already worn
        var watch = new GearWatch();
        check(!watch.due(List.of(row("0", "stick")), List.of()), "no gear carried");
        check(!watch.due(List.of(), List.of(row("head", "iron_helmet"))), "only worn gear");

        // a carried piece is due once; the same pieces again are not
        var carried = List.of(row("3", "iron_helmet"), row("4", "stick"));
        check(watch.due(carried, List.of()), "a carried helmet is due");
        check(!watch.due(carried, List.of()), "the same signature is not due twice");
        // wearing it moves it from the main inventory to a worn slot: nothing carried, so nothing due, and the
        // signature of the dressed body is remembered even though it changed
        check(!watch.due(List.of(row("4", "stick")), List.of(row("head", "iron_helmet"))), "worn helmet");

        // a new piece carried changes the signature
        check(watch.due(List.of(row("5", "iron_boots")), List.of(row("head", "iron_helmet"))), "boots picked up");
        check(!watch.due(List.of(row("5", "iron_boots")), List.of(row("head", "iron_helmet"))), "boots seen");

        // a slot change of the same item is a new signature (a stack moved)
        check(watch.due(List.of(row("9", "iron_boots")), List.of(row("head", "iron_helmet"))), "boots moved slot");

        // the body was busy: refused() makes the same gear due again
        watch.refused();
        check(watch.due(List.of(row("9", "iron_boots")), List.of(row("head", "iron_helmet"))), "due again after refusal");

        // a new body starts clean
        watch.reset();
        check(watch.due(List.of(row("9", "iron_boots")), List.of(row("head", "iron_helmet"))), "due after reset");

        // a peek tells whether gear is waiting without consuming it
        var other = new GearWatch();
        check(other.waiting(carried, List.of()), "waiting");
        check(other.waiting(carried, List.of()), "waiting does not consume");
        check(other.due(carried, List.of()), "still due after a peek");
        check(!other.waiting(carried, List.of()), "no longer waiting once dressed for");
        check(!other.waiting(List.of(), List.of()), "nothing waiting");

        var moved = new GearWatch();
        var pack = List.of(row("3", "golden_helmet"));
        check(moved.due(pack, List.of(row("head", "iron_helmet"), row(GearWatch.DIMENSION, "overworld"))), "new gear");
        check(!moved.due(pack, List.of(row("head", "iron_helmet"), row(GearWatch.DIMENSION, "overworld"))), "dressed for it");
        check(moved.due(pack, List.of(row("head", "iron_helmet"), row(GearWatch.DIMENSION, "the_nether"))), "another dimension, dressed anew");
        System.out.println("GearWatchTest ok");
    }
}
