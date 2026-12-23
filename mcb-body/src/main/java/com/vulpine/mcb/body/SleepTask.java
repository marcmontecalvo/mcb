package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player.BedSleepingProblem;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;

/**
 * The sleep op: lies down in the bed whose head is at {@code pos} through the call the game's own click on a bed makes, so
 * its rules hold (reach, room, monsters near, the hour) and the body counts among the sleepers that skip the night. Done
 * when it is awake again by day. In a dimension where a bed blows up it is never touched.
 */
final class SleepTask implements BodyEntity.Task {
    private final long sequence;
    private final BlockPos head;
    private int ticks;

    private SleepTask(long sequence, BlockPos head) {
        this.sequence = sequence;
        this.head = head;
    }

    static SleepTask start(ServerPlayer player, JsonObject request, long sequence) {
        var at = request.getAsJsonArray("pos");
        var head = new BlockPos(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt());
        var level = player.level();
        var state = level.getBlockState(head);
        if (!(state.getBlock() instanceof AbstractBedBlock bed) || state.getValue(AbstractBedBlock.PART) != BedPart.HEAD) {
            throw new BodyActions.Fail("no_bed");
        }
        var rule = bed.getBedRule(level, head);
        String refused = SleepLogic.refuse(rule.destroyOnUse(), state.getValue(AbstractBedBlock.OCCUPIED));
        if (refused != null) throw new BodyActions.Fail(refused);
        if (player.isUsingItem()) player.stopUsingItem();
        var problem = player.startSleepInBed(bed, state, rule, head).left();
        if (problem.isPresent()) throw new BodyActions.Fail(reason(problem.get()));
        if (!player.isSleeping()) throw new BodyActions.Fail("not_asleep");
        return new SleepTask(sequence, head);
    }

    private static String reason(BedSleepingProblem problem) {
        if (problem == BedSleepingProblem.TOO_FAR_AWAY) return "too_far";
        if (problem == BedSleepingProblem.OBSTRUCTED) return "obstructed";
        if (problem == BedSleepingProblem.NOT_SAFE) return "not_safe";
        return problem == BedSleepingProblem.OTHER_PROBLEM ? "not_asleep" : "not_dark";
    }

    /** The game would let {@code player} sleep where it is now, and no bed blows up there. */
    static boolean bedtime(ServerPlayer player) {
        var level = player.level();
        var bed = (AbstractBedBlock) net.minecraft.world.level.block.Blocks.BED.white();
        var rule = bed.getBedRule(level, player.blockPosition());
        return !rule.destroyOnUse() && rule.canSleep(level);
    }

    @Override public String name() { return "sleep"; }
    @Override public long requestSequence() { return sequence; }

    @Override public String step(ServerPlayer player) {
        ticks++;
        return SleepLogic.step(player.isSleeping(), !player.isSleeping() && bedtime(player));
    }

    /** Gets up, and lets the others' night go on without it. */
    @Override public void stop(ServerPlayer player) {
        if (player.isSleeping()) player.stopSleepInBed(true, true);
    }

    @Override public Map<String, Object> result(ServerPlayer player) {
        var out = new LinkedHashMap<String, Object>();
        out.put("ticks", ticks);
        out.put("bed", java.util.List.of(head.getX(), head.getY(), head.getZ()));
        return out;
    }

    @Override public Map<String, Object> failure(ServerPlayer player) { return result(player); }
}
