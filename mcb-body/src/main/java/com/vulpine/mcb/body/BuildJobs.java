package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.BuildContext;
import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.BuildOptions;
import com.vulpine.mcb.core.build.Phase;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Hosts a build on the same live world and claims used by the bodies' navigators. */
final class BuildJobs implements JobFactory {
    private static final Gson GSON = new Gson();
    private static final int MAX_TEMPLATE_CELLS = 32_768;
    private final Supplier<BlockTable> blockTable;
    private BlockTable blocks;

    BuildJobs(Supplier<BlockTable> blockTable) {
        this.blockTable = blockTable;
    }

    @Override
    public BuildJob create(JobRequest request, JobContext job) {
        Map<String, Object> payload = request.payload();
        if (JobPayload.ids(payload, "bodies").isEmpty()) throw JobPayload.bad("bodies");
        Cell origin = JobPayload.cell(payload.get("origin"), "origin");
        Template template = template(payload, origin);
        int margin = JobPayload.whole(payload.getOrDefault("margin", 1), "margin", 0, 16);
        String phase = payload.containsKey("phase") ? JobPayload.text(payload, "phase") : "all";
        Phase first = switch (phase) {
            case "all", "site" -> Phase.SITE;
            case "structure" -> Phase.STRUCTURE;
            case "details" -> Phase.DETAILS;
            default -> throw JobPayload.bad("phase");
        };
        String until = switch (phase) {
            case "site", "structure" -> phase;
            default -> null;
        };
        Set<Cell> chests = cells(payload, "supply_chests", 64);
        Set<Cell> scaffolds = cells(payload, "scaffolds", MAX_TEMPLATE_CELLS);
        Set<Cell> protectedCells = cells(payload, "protected_cells", 1024);
        protectedCells.addAll(chests);
        Cell table = payload.containsKey("crafting_table") ? JobPayload.cell(payload.get("crafting_table"), "crafting_table") : null;
        if (table != null) protectedCells.add(table);
        BuildOptions options = new BuildOptions(margin, until, protectedCells, scaffolds);

        if (blocks == null) blocks = blockTable.get();
        var world = job.world();
        var pack = GamePack.vanilla();
        var ledger = new SupplyLedger(request.id(), job.hub().claims(), world, pack.items(), RecipeBook.vanilla(),
            StationSpots.reach(() -> new ReachWorld(world, LiveShapes.INSTANCE, blocks)));
        chests.forEach(ledger::addContainer);
        if (table != null) ledger.noteStation(Recipe.Station.CRAFTING_TABLE, table);
        BuildJob build = BuildJob.create(request.id(), template, options,
            BuildContext.live(world, pack.blocks(), job.hub(), ledger, LiveShapes.INSTANCE, blocks, c ->
                world instanceof LiveWorld live && live.level().players().stream().anyMatch(p -> !p.isSpectator()
                    && p.getBoundingBox().intersects(new AABB(c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1)))), first);
        build.adoptScaffolds(scaffolds);
        job.watch(build.watchBox(), build.changes());
        return build;
    }

    private static Template template(Map<String, Object> payload, Cell origin) {
        Map<String, Object> template = JobPayload.object(payload.get("template"), "template");
        List<?> dims = JobPayload.list(template.get("size"), "template.size", 3);
        if (dims.size() != 3) throw JobPayload.bad("template.size");
        long volume = 1;
        for (Object size : dims) volume *= JobPayload.whole(size, "template.size", 1, 256);
        if (volume > MAX_TEMPLATE_CELLS) throw JobPayload.bad("template.size");
        int rotation = JobPayload.whole(payload.getOrDefault("rotation", 0), "rotation", 0, 270);
        if (rotation % 90 != 0) throw JobPayload.bad("rotation");
        if (!(payload.getOrDefault("mirror", false) instanceof Boolean mirror)) throw JobPayload.bad("mirror");
        try {
            return Template.parse(GSON.toJson(template).getBytes(StandardCharsets.UTF_8), origin, rotation, mirror);
        } catch (RuntimeException bad) {
            throw JobPayload.bad("template");
        }
    }

    private static Set<Cell> cells(Map<String, Object> payload, String key, int maximum) {
        Set<Cell> result = new LinkedHashSet<>();
        for (Object row : JobPayload.list(payload.getOrDefault(key, List.of()), key, maximum)) {
            result.add(JobPayload.cell(row, key));
        }
        return result;
    }
}
