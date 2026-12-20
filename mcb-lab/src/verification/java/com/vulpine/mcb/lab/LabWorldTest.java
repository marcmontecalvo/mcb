package com.vulpine.mcb.lab;

import java.util.Arrays;

/** The lab world's origin flag, platform, body fixture and rebuild marker. */
public final class LabWorldTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    private static void rejects(String property, String reason) {
        try { LabWorld.origin(property); } catch (IllegalStateException e) {
            check(e.getMessage().equals(reason), reason + " got " + e.getMessage()); return;
        }
        throw new AssertionError("accepted " + property + ", expected " + reason);
    }

    private static com.mojang.brigadier.exceptions.CommandSyntaxException refusal(String key) {
        var message = net.minecraft.network.chat.Component.translatable(key, "minecraft:overworld", "minecraft:noon");
        return new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(message).create();
    }

    public static void main(String[] args) {
        check(Arrays.equals(LabWorld.origin("1000,80,1000"), new int[]{1000, 80, 1000}), "origin parsed");
        check(Arrays.equals(LabWorld.origin("-5, 70 ,3"), new int[]{-5, 70, 3}), "spaces and negatives");
        rejects(null, "missing_lab_origin");
        rejects("", "missing_lab_origin");
        rejects("1000,80", "invalid_lab_origin");
        rejects("1000,80,1000,1", "invalid_lab_origin");
        rejects("1000,eighty,1000", "invalid_lab_origin");
        rejects("0,-50,0", "invalid_lab_origin");
        rejects("0,310,0", "invalid_lab_origin");

        var fixture = LabWorld.fixture(new int[]{1000, 80, 1000});
        check(fixture.x == 990.5 && fixture.y == 80 && fixture.z == 988.5, "bodies spawn where they did under the datapack");
        int fx = (int) Math.floor(fixture.x) - 1000, fz = (int) Math.floor(fixture.z) - 1000;
        check(LabWorld.stone(fx, -1, fz) && !LabWorld.stone(fx, 0, fz) && !LabWorld.stone(fx, 1, fz),
                "the fixture stands on the platform with headroom");

        check(LabWorld.stone(0, -1, 0) && LabWorld.stone(16, -4, -16) && LabWorld.stone(-16, -1, 16), "platform corners");
        check(!LabWorld.stone(17, -1, 0) && !LabWorld.stone(0, -1, -17), "nothing past the platform edge");
        check(!LabWorld.stone(0, -5, 0) && !LabWorld.stone(0, 0, 0), "platform is four layers thick");
        check(!LabWorld.stone(0, 0, 12), "no C1 log: the course harness is gone");

        int[] origin = {1000, 80, 1000};
        String marker = LabWorld.marker(origin);
        check(LabWorld.built(marker, origin), "a matching marker skips the rebuild");
        check(!LabWorld.built(marker, new int[]{1000, 80, 1001}), "a moved origin rebuilds");
        check(!LabWorld.built(null, origin), "no marker rebuilds");
        check(!LabWorld.built("{\"schema_version\":0,\"origin\":[1000,80,1000]}", origin), "an older schema rebuilds");
        check(!LabWorld.built("not json", origin), "an unreadable marker rebuilds");
        check(!LabWorld.built("{\"origin\":[1000,80]}", origin), "a malformed marker rebuilds");

        // A world that already holds a setting (the old datapack froze it at noon) is not a failure:
        // 26.3's time and gamerule commands throw when nothing would change.
        check(LabWorld.alreadyThere(refusal("commands.time.set.already_at_time_marker")), "already noon");
        check(LabWorld.alreadyThere(refusal("commands.time.set.already_at_time")), "already at the tick");
        check(LabWorld.alreadyThere(refusal("commands.gamerule.not_set")), "gamerule already set");
        check(!LabWorld.alreadyThere(refusal("commands.time.no_time_marker_found")), "an unknown marker stays loud");
        check(!LabWorld.alreadyThere(refusal("commands.setworldspawn.failure.not_overworld")), "other refusals stay loud");
        check(!LabWorld.alreadyThere(com.mojang.brigadier.exceptions.CommandSyntaxException.BUILT_IN_EXCEPTIONS
                .dispatcherUnknownCommand().create()), "an unknown command stays loud");
        System.out.println("LabWorldTest ok");
    }
}
