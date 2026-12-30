package com.vulpine.mcb.body;

/** The water bucket a smash that did not land puts down under a fall that would hurt. */
public final class CushionTest {
    public static void main(String[] args) {
        // the blow landed: the game forgave the fall, nothing to put down
        check(!Cushion.place(true, false, true, -1.5, 2, true), "a blow that landed needs no water");
        // a miss over a drop that hurts, bucket in the pack, the ground in reach: water now
        check(Cushion.place(false, false, true, -1.5, 3, true), "a miss, a lethal drop, the ground in reach");
        check(Cushion.place(false, false, true, -3.0, Cushion.REACH, true), "right at the edge of reach");
        // the blow is due on the next tick: water now would end the fall and put the bucket in the hand (live 20261230T003800685877Z)
        check(!Cushion.place(false, true, true, -1.94, 2.2, true), "the blow first");
        // too early: the ground is out of reach, water would hang in the air
        check(!Cushion.place(false, false, true, -1.5, Cushion.REACH + 0.5, true), "ground not yet in reach");
        // nothing to gain: a fall that costs nothing, no bucket, or still rising
        check(!Cushion.place(false, false, true, -1.5, 3, false), "a survivable fall keeps its bucket");
        check(!Cushion.place(false, false, false, -1.5, 3, true), "no bucket");
        check(!Cushion.place(false, false, true, 0.2, 3, true), "still rising");
        // the miss is judged on the whole drop: what is already fallen plus what is left
        check(Cushion.unsurvivableFall(30, 2) == 32, "fall so far and what lies below");
        System.out.println("CushionTest ok");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
