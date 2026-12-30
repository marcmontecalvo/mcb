package com.vulpine.mcb.body;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class GearLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static GearLogic.Piece piece(int index, String item, GearLogic.Slot slot, double armor, double toughness,
                                         int protection, int left) {
        return new GearLogic.Piece(index, "minecraft:" + item, slot, armor, toughness, protection, left);
    }

    public static void main(String[] args) {
        var H = GearLogic.Slot.HEAD; var C = GearLogic.Slot.CHEST; var L = GearLogic.Slot.LEGS;
        var F = GearLogic.Slot.FEET; var O = GearLogic.Slot.OFFHAND;
        var ironHelmet = piece(3, "iron_helmet", H, 2, 0, 0, 165);
        var ironChest = piece(4, "iron_chestplate", C, 6, 0, 0, 240);
        var ironLegs = piece(5, "iron_leggings", L, 5, 0, 0, 225);
        var ironBoots = piece(6, "iron_boots", F, 2, 0, 0, 195);
        var shield = piece(7, "shield", O, 0, 0, 0, 336);

        // a full set and a shield carried, nothing worn: each goes on
        var moves = GearLogic.plan(List.of(ironHelmet, ironChest, ironLegs, ironBoots, shield), Map.of(), Set.of());
        check(moves.size() == 5, "five moves: " + moves);
        check(moves.contains(new GearLogic.Move(4, C)) && moves.contains(new GearLogic.Move(7, O)), "chest and shield");
        // the armor a set gives, from its pieces: the attribute updates only on the body's next tick
        check(GearLogic.armor(List.of(ironHelmet, ironChest, ironLegs, ironBoots, shield)) == 15, "iron set is 15");
        check(GearLogic.armor(List.of()) == 0, "nothing worn is 0");

        // the better piece of a slot wins: armor first, then toughness, protection, durability left
        var leather = piece(8, "leather_chestplate", C, 3, 0, 0, 80);
        var diamond = piece(9, "diamond_chestplate", C, 8, 2, 0, 528);
        check(GearLogic.plan(List.of(leather, ironChest, diamond), Map.of(), Set.of())
                .equals(List.of(new GearLogic.Move(9, C))), "the diamond chestplate");
        var enchanted = piece(10, "iron_chestplate", C, 6, 0, 2, 240);
        check(GearLogic.plan(List.of(ironChest, enchanted), Map.of(), Set.of())
                .equals(List.of(new GearLogic.Move(10, C))), "protection breaks an armor tie");
        var worn = piece(11, "iron_chestplate", C, 6, 0, 0, 30);
        check(GearLogic.better(ironChest, worn) && !GearLogic.better(worn, ironChest), "more durability left");

        // a worn piece at least as good stays on: nothing to do
        check(GearLogic.plan(List.of(leather), Map.of(C, ironChest), Set.of()).isEmpty(), "worn iron stays");
        check(GearLogic.plan(List.of(ironChest), Map.of(C, piece(40, "iron_chestplate", C, 6, 0, 0, 240)), Set.of())
                .isEmpty(), "an equal piece is no upgrade");
        check(GearLogic.plan(List.of(diamond), Map.of(C, ironChest), Set.of())
                .equals(List.of(new GearLogic.Move(9, C))), "an upgrade swaps in");

        // an off hand holding something that is not gear (a totem, a torch) is left alone
        check(GearLogic.plan(List.of(shield), Map.of(), Set.of(O)).isEmpty(), "the totem stays in the off hand");
        // a piece with no armor never goes in an armor slot (a carved pumpkin, an elytra as armor)
        check(GearLogic.plan(List.of(piece(12, "carved_pumpkin", H, 0, 0, 0, 0)), Map.of(), Set.of()).isEmpty(),
                "no armor, no move");


        // among piglins one piece is gold: the one that costs the least armor, and only one
        var goldHelmet = piece(30, "golden_helmet", H, 2, 0, 0, 77);
        var goldBoots = piece(31, "golden_boots", F, 1, 0, 0, 91);
        var iron = Map.of(H, ironHelmet, C, ironChest, L, ironLegs, F, ironBoots);
        var general = GearLogic.Threat.GENERAL;
        check(GearLogic.plan(List.of(goldHelmet, goldBoots), iron, Set.of(), general, true)
                .equals(List.of(new GearLogic.Move(30, H))), "the gold helmet, as good as iron");
        check(GearLogic.plan(List.of(goldHelmet, goldBoots), iron, Set.of(), general, false).isEmpty(), "no gold elsewhere");
        check(GearLogic.plan(List.of(ironHelmet), Map.of(H, goldHelmet), Set.of(), general, true).isEmpty(), "the gold stays on");
        check(GearLogic.plan(List.of(ironHelmet), Map.of(H, goldHelmet), Set.of(), general, false)
                .equals(List.of(new GearLogic.Move(3, H))), "and off again outside");
        check(GearLogic.plan(List.of(ironHelmet, ironBoots, goldBoots), Map.of(), Set.of(), general, true)
                .equals(List.of(new GearLogic.Move(3, H), new GearLogic.Move(31, F))), "dressed whole, the boots of gold");
        check(GearLogic.plan(List.of(ironBoots), Map.of(), Set.of(), general, true).size() == 1, "none carried, none worn");

        // enchantments: each protection kind counts by what it soaks (vanilla EPF: protection 1, fire/blast/projectile 2, feather falling 3 for a fall)
        var plain = piece(20, "diamond_chestplate", C, 8, 2, 0, 528);
        var prot = new GearLogic.Piece(21, "minecraft:diamond_chestplate", C, 8, 2, Map.of("minecraft:protection", 3), 528);
        var blast = new GearLogic.Piece(22, "minecraft:diamond_chestplate", C, 8, 2, Map.of("minecraft:blast_protection", 4), 528);
        var proj = new GearLogic.Piece(23, "minecraft:diamond_chestplate", C, 8, 2, Map.of("minecraft:projectile_protection", 4), 528);
        check(GearLogic.epf(prot, GearLogic.Threat.GENERAL) == 3, "protection is 1 per level");
        check(GearLogic.epf(blast, GearLogic.Threat.GENERAL) == 0, "blast protection does nothing against a sword");
        check(GearLogic.epf(blast, GearLogic.Threat.EXPLOSION) == 8, "blast protection IV is 8 against an explosion");
        check(GearLogic.epf(proj, GearLogic.Threat.PROJECTILE) == 8, "projectile protection IV is 8 against arrows");
        check(GearLogic.epf(prot, GearLogic.Threat.EXPLOSION) == 3, "protection still counts against an explosion");
        check(GearLogic.plan(List.of(plain, blast, prot), Map.of(), Set.of()).equals(List.of(new GearLogic.Move(21, C))),
                "protection III over blast IV against a sword");
        check(GearLogic.plan(List.of(plain, blast, prot), Map.of(), Set.of(), GearLogic.Threat.EXPLOSION)
                .equals(List.of(new GearLogic.Move(22, C))), "blast IV over protection III against explosions");
        var feather = new GearLogic.Piece(24, "minecraft:diamond_boots", F, 3, 2, Map.of("minecraft:feather_falling", 4), 400);
        check(GearLogic.epf(feather, GearLogic.Threat.FALL) == 12, "feather falling IV is 12 against a fall");
        check(GearLogic.epf(feather, GearLogic.Threat.GENERAL) == 0, "feather falling is nothing against a sword");
        // an Unbreaking piece outlasts a plain one with the same armor: it wins the tie on durability
        var plainOld = piece(25, "iron_chestplate", C, 6, 0, 0, 100);
        var unbreaking = new GearLogic.Piece(26, "minecraft:iron_chestplate", C, 6, 0, Map.of("minecraft:unbreaking", 3), 100);
        check(GearLogic.better(unbreaking, plainOld), "unbreaking III lasts four times longer");
        // a full-durability plain piece still beats a nearly broken Unbreaking one by life left
        var brokenUnbreaking = new GearLogic.Piece(27, "minecraft:iron_chestplate", C, 6, 0, Map.of("minecraft:unbreaking", 3), 5);
        check(GearLogic.better(plainOld, brokenUnbreaking), "a nearly broken piece loses even with unbreaking");
        check(GearLogic.threatOf("explosion").equals(GearLogic.Threat.EXPLOSION) && GearLogic.threatOf("nonsense").equals(GearLogic.Threat.GENERAL),
                "threat names");

        check(GearLogic.slotName(O).equals("offhand") && GearLogic.slotName(H).equals("head"), "slot names");
        System.out.println("GearLogicTest ok");
    }
}
