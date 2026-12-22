package com.vulpine.mcb.body;

import java.util.HashMap;
import java.util.Map;

/** The way out of a solid block, decided without a server. */
public final class EntombedLogicTest {
    private record Key(int x, int y, int z) { }
    private static int checks;
    private static void check(boolean yes, String label) {
        checks++; if (!yes) throw new AssertionError(label);
    }

    /** A world of the given default kind with overrides. */
    private static final class World implements EntombedLogic.Probe {
        final Map<Key, EntombedLogic.Kind> cells = new HashMap<>();
        final EntombedLogic.Kind fill;
        World(EntombedLogic.Kind fill) { this.fill = fill; }
        World set(int x, int y, int z, EntombedLogic.Kind kind) { cells.put(new Key(x, y, z), kind); return this; }
        public EntombedLogic.Kind kind(int x, int y, int z) { return cells.getOrDefault(new Key(x, y, z), fill); }
    }
    private static final EntombedLogic.Kind OPEN = EntombedLogic.Kind.OPEN;
    private static final EntombedLogic.Kind SOLID = EntombedLogic.Kind.SOLID;
    private static final EntombedLogic.Kind BLOCKED = EntombedLogic.Kind.BLOCKED;

    private static void freeBodyDoesNothing() {
        check(EntombedLogic.decide(new World(OPEN), 0, 0, 0).type() == EntombedLogic.Type.NONE, "open air: none");
        // Standing in a 1x2 slot in stone is not embedded: both cells are open.
        var slot = new World(SOLID).set(0, 0, 0, OPEN).set(0, 1, 0, OPEN);
        check(EntombedLogic.decide(slot, 0, 0, 0).type() == EntombedLogic.Type.NONE, "free slot: none");
    }

    private static void headInStoneDigsTheHead() {
        // Feet open, head cell solid, stone all around: the head cell is the one to clear.
        var world = new World(SOLID).set(0, 0, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG && d.x() == 0 && d.y() == 1 && d.z() == 0, "head cell dug");
    }

    private static void buriedBodyDigsItsOwnCellFirst() {
        var world = new World(SOLID);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG, "buried: dig");
        check(Math.abs(d.x()) + Math.abs(d.y()) + Math.abs(d.z()) <= 1, "buried: a cell the body touches");
    }

    private static void walksOutWhenASideIsOpen() {
        // Feet in stone, head free, open slot to the east: step, don't dig.
        var world = new World(SOLID).set(0, 0, 0, SOLID).set(0, 1, 0, OPEN)
                .set(1, 0, 0, OPEN).set(1, 1, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.WALK && d.x() == 1 && d.z() == 0, "walks east into the open slot");
    }

    private static void headInStoneDigsBeforeWalking() {
        // Head in a wall with an open slot to the east: a walk cannot stop the choking (the game pushes the
        // body about while its eye is in stone), so the head cell is cleared first.
        var world = new World(SOLID).set(0, 0, 0, SOLID).set(0, 1, 0, SOLID)
                .set(1, 0, 0, OPEN).set(1, 1, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG && d.x() == 0 && d.y() == 1 && d.z() == 0, "head cell dug before any step");
        // Same with the feet open and only the head in stone.
        var headOnly = new World(SOLID).set(0, 0, 0, OPEN).set(1, 0, 0, OPEN).set(1, 1, 0, OPEN);
        var e = EntombedLogic.decide(headOnly, 0, 0, 0);
        check(e.type() == EntombedLogic.Type.DIG && e.y() == 1, "head-only stone: dig the head, don't walk");
    }

    private static void feetInStoneDigsOwnCellNotANeighbour() {
        // Head free, feet in stone, stone all around: a neighbour is out of sight past the body's own cell,
        // so the feet cell is the one to clear.
        var world = new World(SOLID).set(0, 1, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG && d.x() == 0 && d.y() == 0 && d.z() == 0, "feet cell dug");
        // A solid wall one cell thick beside the body with open space behind it: still the own cell first.
        var wall = new World(SOLID).set(0, 1, 0, OPEN).set(0, 0, -2, OPEN).set(0, 1, -2, OPEN);
        var e = EntombedLogic.decide(wall, 0, 0, 0);
        check(e.type() == EntombedLogic.Type.DIG && e.x() == 0 && e.y() == 0 && e.z() == 0, "feet cell dug before the wall");
    }

    private static void prefersTheShorterDig() {
        // A thin wall to the west (one solid between the body and a cave), stone elsewhere.
        var world = new World(SOLID).set(0, 0, 0, OPEN).set(0, 1, 0, SOLID)
                .set(-2, 0, 0, OPEN).set(-2, 1, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG, "digs");
        check((d.x() == -1 && d.y() == 0) || (d.x() == 0 && d.y() == 1), "digs one of the cells on the cheapest way");
    }

    private static void neverDigsUnbreakableOrBlocked() {
        // Bedrock above and below, the only way is east through stone.
        var world = new World(BLOCKED).set(0, 0, 0, SOLID).set(0, 1, 0, SOLID)
                .set(1, 0, 0, SOLID).set(1, 1, 0, SOLID).set(2, 0, 0, OPEN).set(2, 1, 0, OPEN);
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG, "digs through stone toward the open cell");
        check(world.kind(d.x(), d.y(), d.z()) == SOLID, "the dug cell is breakable");
        // Walled by bedrock: its own two cells are still breakable, and clearing the head stops the choking.
        var walled = new World(BLOCKED).set(0, 0, 0, SOLID).set(0, 1, 0, SOLID);
        var own = EntombedLogic.decide(walled, 0, 0, 0);
        check(own.type() == EntombedLogic.Type.DIG && own.x() == 0 && own.z() == 0 && own.y() == 1, "walled: head cell dug");
        // The head cell is unbreakable: digging the feet cell would not help, so there is nothing to do.
        var capped = new World(BLOCKED).set(0, 0, 0, SOLID);
        check(EntombedLogic.decide(capped, 0, 0, 0).type() == EntombedLogic.Type.NONE, "unbreakable head cell: none");
    }

    private static void headFirstThenFeet() {
        var world = new World(SOLID);
        var first = EntombedLogic.decide(world, 0, 0, 0);
        check(first.type() == EntombedLogic.Type.DIG && first.y() == 1, "buried: the head cell goes first");
        world.set(0, 1, 0, OPEN);
        var second = EntombedLogic.decide(world, 0, 0, 0);
        check(second.type() == EntombedLogic.Type.DIG && second.y() == 0, "then the feet cell");
        world.set(0, 0, 0, OPEN);
        check(EntombedLogic.decide(world, 0, 0, 0).type() == EntombedLogic.Type.NONE, "pocket cleared: done");
    }

    private static void digsUpwardWhenOnlyTheSurfaceIsOpen() {
        var world = new World(SOLID);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) { world.set(x, 4, z, OPEN).set(x, 5, z, OPEN); }
        var d = EntombedLogic.decide(world, 0, 0, 0);
        check(d.type() == EntombedLogic.Type.DIG, "digs toward the surface");
        check(d.y() >= 0 && d.y() <= 1, "starts with a cell at the body");
    }

    private static void digRequestUsesThePosArrayTheBreakOpReads() {
        var request = EntombedLogic.digRequest(990, 81, 988);
        var pos = request.getAsJsonArray("pos");
        check(pos != null && pos.size() == 3, "request carries a three-element pos array");
        check(pos.get(0).getAsInt() == 990 && pos.get(1).getAsInt() == 81 && pos.get(2).getAsInt() == 988,
                "pos holds x, y, z in order");
        check(request.get("drops_optional").getAsBoolean(), "drops are optional for an escape");
    }

    public static void main(String[] args) {
        digRequestUsesThePosArrayTheBreakOpReads();
        freeBodyDoesNothing();
        headInStoneDigsTheHead();
        buriedBodyDigsItsOwnCellFirst();
        walksOutWhenASideIsOpen();
        headInStoneDigsBeforeWalking();
        feetInStoneDigsOwnCellNotANeighbour();
        prefersTheShorterDig();
        neverDigsUnbreakableOrBlocked();
        digsUpwardWhenOnlyTheSurfaceIsOpen();
        headFirstThenFeet();
        System.out.println("EntombedLogic: " + checks + " checks passed");
    }
}
