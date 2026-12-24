package com.vulpine.mcb.body;

import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.creative.CreativeBuildJob;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.world.Cell;

import java.util.Map;
import java.util.function.Supplier;

/**
 * Hosts a creative body's build ({@link CreativeBuildJob}) on the live world: the template, origin, rotation and mirror
 * of a {@code build} request ({@link BuildJobs}), which it refuses for the same reasons. It takes nothing from chests
 * and leaves nothing behind, so it reads no other field.
 */
final class CreativeBuildJobs implements JobFactory {
    /** Of the 50 ms of a tick. */
    private static final long PLAN_NANOS = 20_000_000;

    private final Supplier<BlockTable> blockTable;
    private final BlockShapes shapes;
    private BlockTable blocks;

    CreativeBuildJobs(Supplier<BlockTable> blockTable, BlockShapes shapes) {
        this.blockTable = blockTable;
        this.shapes = shapes;
    }

    @Override
    public CreativeBuildJob create(JobRequest request, JobContext job) {
        Map<String, Object> payload = request.payload();
        if (JobPayload.ids(payload, "bodies").isEmpty()) throw JobPayload.bad("bodies");
        Cell origin = JobPayload.cell(payload.get("origin"), "origin");
        Template template = BuildJobs.template(payload, origin, GamePack.vanilla().blocks(), job.world());
        BuildJobs.inWorld(template, job.world());
        if (blocks == null) blocks = blockTable.get();
        var build = new CreativeBuildJob(request.id(), job.world(), shapes, blocks, template.cells(), template.data(), job.entities()).within(PLAN_NANOS);
        if (!request.progress().isEmpty()) build.goOn(request.progress());
        job.watch(build.watchBox(), build.changes());
        job.hold(build.watchBox());
        return build;
    }
}
