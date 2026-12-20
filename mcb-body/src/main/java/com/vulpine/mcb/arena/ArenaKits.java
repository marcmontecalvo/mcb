package com.vulpine.mcb.arena;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.kit.KitError;
import com.vulpine.mcb.core.arena.kit.KitJson;
import com.vulpine.mcb.core.arena.kit.KitLibrary;
import com.vulpine.mcb.core.arena.kit.KitPlan;
import com.vulpine.mcb.core.arena.kit.KitValidationError;
import com.vulpine.mcb.core.arena.kit.KitValidator;
import com.vulpine.mcb.core.arena.kit.MatchKitsRequest;
import com.vulpine.mcb.core.arena.kit.PowerScore;
import com.vulpine.mcb.core.arena.kit.RolePresets;
import com.vulpine.mcb.core.arena.kit.RolesRequest;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The arena kit ops and plans (pure, checked by ArenaKitsTest): the {@code arena_kits} actions run against the kit
 * library, and a match's {@code kits} and {@code roles} become a {@link KitPlan}. The rules live in
 * {@code mcb-core/arena}; this class only carries them across the op boundary, turning every {@link KitError} into the
 * {@link ArenaFail} (reason, detail, issues) the op answers with.
 */
public final class ArenaKits {
    private ArenaKits() {}

    /** The store beside the world when {@code -Dmcb.arena.kits} names none. */
    public static final String WORLD_STORE = "mcb_arena_kits.json";

    /** The kit library at {@code configured} (the {@code mcb.arena.kits} property), else in {@code worldDir}. */
    public static KitLibrary open(String configured, Path worldDir) {
        return new KitLibrary(configured == null || configured.isBlank() ? worldDir.resolve(WORLD_STORE) : Path.of(configured.strip()));
    }

    /** A kit error as the op's refusal: its code is the reason, a validation error's messages are the issues. */
    public static ArenaFail fail(KitError error) {
        var issues = error instanceof KitValidationError invalid
                ? invalid.issues().stream().map(i -> i.message()).toList() : List.<String>of();
        return new ArenaFail(error.code(), error.getMessage(), issues);
    }

    /** What an {@code arena_kits} request answers with (values are JSON elements the event serializes as they are). */
    public static Map<String, Object> run(KitLibrary library, ArenaRequests.KitsOp op) {
        var out = new LinkedHashMap<String, Object>();
        try {
            switch (op.action()) {
                case "list" -> {
                    out.put("kits", KitJson.list(library.listKits(), op.includeCompiled()));
                    if (op.catalog()) out.put("catalog", KitJson.catalog());
                }
                case "get" -> out.put("kit", KitJson.kit(library.getKit(op.id()), op.includeCompiled()));
                case "catalog" -> out.put("catalog", KitJson.catalog());
                case "check" -> {
                    var kit = KitValidator.validateOrThrow(op.kit());
                    out.put("valid", true);
                    out.put("kit", KitJson.spec(kit.id(), kit.name(), kit.description(), kit.items()));
                    out.put("power", KitJson.score(PowerScore.of(kit.items())));
                    out.put("compiled", KitJson.compiled(kit.items()));
                }
                case "create" -> out.put("kit", KitJson.kit(library.create(op.kit()), true));
                case "update" -> out.put("kit", KitJson.kit(library.update(op.id(), op.kit()), true));
                case "delete" -> out.put("deleted", new com.google.gson.JsonPrimitive(library.delete(op.id())));
                case "duplicate" -> out.put("kit", KitJson.kit(
                        library.cloneAndTweak(op.id(), op.name(), op.newId(), op.description(), op.tweak()), true));
                default -> throw ArenaRequests.bad("unknown action " + op.action());
            }
        } catch (KitError error) {
            throw fail(error);
        }
        return out;
    }

    /** The plan for a match with the bundled role presets; {@code null} when it asks for neither kits nor roles. */
    public static KitPlan plan(KitLibrary library, MatchKitsRequest kits, RolesRequest roles, List<String> participants,
                               Map<String, List<String>> teams) {
        return plan(library, kits, roles, participants, teams, RolePresets.bundled());
    }

    public static KitPlan plan(KitLibrary library, MatchKitsRequest kits, RolesRequest roles, List<String> participants,
                               Map<String, List<String>> teams, RolePresets.Source presets) {
        try {
            return KitPlan.build(library, kits, roles, presets, participants, teams);
        } catch (KitError error) {
            throw fail(error);
        }
    }

    /** The plan's assignment as a JSON element the status and events carry, or {@code null} for no plan. */
    public static JsonObject report(KitPlan plan) {
        return plan == null ? null : plan.toJson();
    }
}
