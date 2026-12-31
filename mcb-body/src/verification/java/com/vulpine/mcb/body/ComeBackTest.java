package com.vulpine.mcb.body;

import java.util.Set;
import net.minecraft.world.phys.Vec3;

/** Where a body that comes back to the world is put when what it stood in is something else by now. */
public final class ComeBackTest {
    private static void check(Vec3 want, Vec3 got, String label) { if (!want.equals(got)) throw new AssertionError(label + ": " + got + ", not " + want); }

    public static void main(String[] args) {
        Vec3 at = new Vec3(212.5, -16, 190.5);
        check(at, ComeBack.to(at, p -> true, p -> true), "a free place is taken as it is");
        check(at.add(0, 1.5, 0), ComeBack.to(at, p -> p.y >= -14.5, p -> true), "on a garden wall: up out of it");
        // the chest it stood on has another on it now: two heights up nothing is free, the cell beside is
        Vec3 beside = new Vec3(211.5, -16, 190.5), far = new Vec3(212.5, -16, 195.5);
        Set<Vec3> free = Set.of(beside, far);
        check(beside, ComeBack.to(at, free::contains, p -> true), "built in: the nearest place that is free");
        check(far, ComeBack.to(at, free::contains, p -> !p.equals(beside)), "with something under it to stand on");
        check(at, ComeBack.to(at, p -> false, p -> true), "nothing free round it: where it was");
    }
}
