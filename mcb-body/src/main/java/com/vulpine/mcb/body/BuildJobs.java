package com.vulpine.mcb.body;

import com.google.gson.Gson;
import com.vulpine.mcb.core.build.BuildContext;
import com.vulpine.mcb.core.build.BuildJob;
import com.vulpine.mcb.core.build.BuildOptions;
import com.vulpine.mcb.core.build.ChestView;
import com.vulpine.mcb.core.build.Phase;
import com.vulpine.mcb.core.build.rules.States;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.BlockFacts;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.Recipe;
import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobFactory;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.JobRequest;
import com.vulpine.mcb.core.reach.BlockShapes;
import com.vulpine.mcb.core.reach.BlockTable;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.redstone.Devices;
import com.vulpine.mcb.core.supply.RecipeBook;
import com.vulpine.mcb.core.crew.CrewStocks;
import com.vulpine.mcb.core.supply.StationSpots;
import com.vulpine.mcb.core.supply.SupplyLedger;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Hosts a build on the same live world and claims used by the bodies' navigators. Every payload the job could not
 * run is refused before anything is watched or claimed, {@code bad_request} with the field and what is wrong with it.
 */
final class BuildJobs implements JobFactory {
    private static final Gson GSON = new Gson();
    /** The survival base dome's box is 3.7 million; a template takes some four bytes a cell once its job runs. */
    private static final int MAX_TEMPLATE_CELLS = 16_777_216;
    /** The world is 384 high. */
    private static final int MAX_TEMPLATE_SIDE = 512;
    private static final int MAX_PALETTE = 4_096;
    static final int MAX_CHESTS = 64;
    private static final int MAX_PROTECTED = 1_024;
    private final Supplier<BlockTable> blockTable;
    private final BlockShapes shapes;
    private final CrewStocks stocks;
    private final JobFactory gather;
    private final Function<ServerPlayer, String> bodyIdOf;
    private BlockTable blocks;

    /**
     * {@code shapes}: reach's block shapes, {@link LiveShapes} on a server. {@code stocks}: the crew stock a job
     * reads, its first body's crew's in its dimension. {@code gather}: the gather job's factory, which a builder short of
     * a material runs on its own body ({@link GatherErrand}). {@code bodyIdOf}: which body a player is, null for a real
     * player (a body leaving a cell is not held there by its own box).
     */
    BuildJobs(Supplier<BlockTable> blockTable, BlockShapes shapes, CrewStocks stocks, JobFactory gather,
              Function<ServerPlayer, String> bodyIdOf) {
        this.blockTable = blockTable;
        this.shapes = shapes;
        this.stocks = stocks;
        this.gather = gather;
        this.bodyIdOf = bodyIdOf;
    }

    /** Some player's box (a spectator's never) meets the cell, other than that of the body {@code except} (null: any). */
    private boolean occupied(WorldView world, Cell c, String except) {
        return world instanceof LiveWorld live && live.level().players().stream().anyMatch(p -> !p.isSpectator()
            && (except == null || !except.equals(bodyIdOf.apply(p)))
            && p.getBoundingBox().intersects(new AABB(c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1)));
    }

    @Override
    public BuildJob create(JobRequest request, JobContext job) {
        Map<String, Object> payload = request.payload();
        if (JobPayload.ids(payload, "bodies").isEmpty()) throw JobPayload.bad("bodies");
        Cell origin = JobPayload.cell(payload.get("origin"), "origin");
        var pack = GamePack.vanilla();
        Template template = template(payload, origin, pack.blocks(), job.world());
        int margin = JobPayload.whole(payload.getOrDefault("margin", 1), "margin", 0, 16);
        String phase = payload.containsKey("phase") ? JobPayload.text(payload, "phase") : "all";
        Phase first = switch (phase) {
            case "all", "site" -> Phase.SITE;
            // "set_in": the ground is as it is wanted, and what is drawn is set into it
            case "structure", "set_in" -> Phase.STRUCTURE;
            case "details" -> Phase.DETAILS;
            default -> throw JobPayload.bad("phase");
        };
        String until = switch (phase) {
            case "site", "structure" -> phase;
            default -> null;
        };
        Set<Cell> chests = cells(payload, "supply_chests", MAX_CHESTS);
        if (!(payload.getOrDefault("chests_here", false) instanceof Boolean chestsHere)) throw JobPayload.bad("chests_here");
        // whoever says "the chests here" beside a house half built sees its own barrels too: those are furniture
        if (chestsHere) chests.removeIf(template.cells()::containsKey);
        Set<Cell> scaffolds = cells(payload, "scaffolds", BuildJob.MAX_SCAFFOLDS);
        Set<Cell> protectedCells = cells(payload, "protected_cells", MAX_PROTECTED);
        // the crew's furnaces of an earlier phase (a stage's "furnaces"): smelted in again, kept standing
        Set<Cell> furnaces = cells(payload, "furnaces", MAX_CHESTS);
        Cell table = payload.get("crafting_table") == null ? null : JobPayload.cell(payload.get("crafting_table"), "crafting_table");
        // a chest, furnace or table the house must replace would be protected and wanted gone at once: the job could not end
        outside(template, chests, "supply_chests");
        outside(template, furnaces, "furnaces");
        outside(template, protectedCells, "protected_cells");
        if (table != null) outside(template, Set.of(table), "crafting_table");
        inWorld(template, job.world());
        protectedCells.addAll(chests);
        protectedCells.addAll(furnaces);
        if (table != null) protectedCells.add(table);
        BuildOptions options = new BuildOptions(margin, until, protectedCells, scaffolds, phase.equals("set_in"));

        if (blocks == null) blocks = blockTable.get();
        var world = job.world();
        var ledger = new SupplyLedger(request.id(), job.hub().claims(), stocks.of(request, job), pack.items(), RecipeBook.vanilla(),
            StationSpots.reach(() -> new ReachWorld(world, shapes, blocks)));
        chests.forEach(ledger::addContainer);
        furnaces.forEach(ledger.furnaces()::note);
        if (table != null) ledger.noteStation(Recipe.Station.CRAFTING_TABLE, table);
        BuildJob build = BuildJob.create(request.id(), template, options,
            BuildContext.live(world, job.drops(), pack.blocks(), job.hub(), ledger, shapes, blocks,
                (c, except) -> occupied(world, c, except), job.dimension(), new GatherErrand(gather, job, request.id()))
                .withEntities(job.entities())
                .withChests(chestsHere && world instanceof LiveWorld live ? (site, near) -> LiveChests.near(live.level(), site, near) : ChestView.NONE), first);
        build.adoptScaffolds(scaffolds);
        if (!request.progress().isEmpty()) build.goOn(request.progress());
        job.watch(build.watchBox(), build.changes());
        return build;
    }

    static Template template(Map<String, Object> payload, Cell origin, BlockFacts facts, WorldView world) {
        Map<String, Object> template = payload.containsKey("device") ? device(payload) : JobPayload.object(payload.get("template"), "template");
        JobPayload.whole(template.get("schema"), "template.schema", 1, 2);
        List<?> dims = JobPayload.list(template.get("size"), "template.size", 3);
        if (dims.size() != 3) throw JobPayload.bad("template.size: three whole numbers");
        long volume = 1;
        for (Object size : dims) volume *= JobPayload.whole(size, "template.size", 1, MAX_TEMPLATE_SIDE);
        if (volume > MAX_TEMPLATE_CELLS) throw JobPayload.bad("template.size: " + volume + " cells, at most " + MAX_TEMPLATE_CELLS);
        for (Object entry : JobPayload.list(template.get("palette"), "template.palette", MAX_PALETTE)) {
            if (!(entry instanceof String state) || state.isEmpty()) throw JobPayload.bad("template.palette: block state names");
            String name = block(state);
            if (!facts.has(name) && !States.AIR.contains(name) && !Template.AS_IS.equals(name)) throw JobPayload.bad("template.palette: unknown block " + state);
        }
        if (!(template.get("blocks") instanceof String)) throw JobPayload.bad("template.blocks");
        int rotation = JobPayload.whole(payload.getOrDefault("rotation", 0), "rotation", 0, 270);
        if (rotation % 90 != 0) throw JobPayload.bad("rotation");
        if (!(payload.getOrDefault("mirror", false) instanceof Boolean mirror)) throw JobPayload.bad("mirror");
        try {
            return Template.parse(GSON.toJson(template).getBytes(StandardCharsets.UTF_8), origin, rotation, mirror)
                .named(key -> ItemKey.exact(key) ? ItemKeys.canonical(key, ((LiveWorld) world).level().registryAccess()) : key);
        } catch (RuntimeException bad) {
            throw JobPayload.bad("template: " + bad.getMessage());
        }
    }

    /** The build file of a redstone device by its name ({@link Devices}). */
    private static Map<String, Object> device(Map<String, Object> payload) {
        if (payload.containsKey("template")) throw JobPayload.bad("device: with a template too");
        return Devices.asked(payload).build();
    }

    private static String block(String state) {
        try {
            return States.parse(state).name();
        } catch (RuntimeException bad) {
            throw JobPayload.bad("template.palette: not a block state: " + state);
        }
    }

    private static void outside(Template template, Set<Cell> cells, String field) {
        for (Cell c : cells) {
            if (template.cells().containsKey(c)) throw JobPayload.bad(field + ": " + c.text() + " is inside the template");
        }
    }

    /** Every cell is between the world's floor and ceiling: outside them the live world answers void air, which no block replaces. */
    static void inWorld(Template template, WorldView world) {
        // height alone decides it
        for (Cell c : List.of(template.bounds().min(), template.bounds().max())) {
            if ("minecraft:void_air".equals(world.state(c))) throw JobPayload.bad("origin: " + c.text() + " is outside the world");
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
