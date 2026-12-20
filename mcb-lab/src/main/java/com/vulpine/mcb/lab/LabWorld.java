package com.vulpine.mcb.lab;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Set;

/**
 * The lab world around {@code -Dmclab.origin}: a cleared box with a stone platform, the world
 * spawn on it, noon, clear weather and no mob spawns. Built once per origin, on the server thread
 * at start, before the lab bridge accepts a request; a marker file in the world records the origin.
 * This replaced the October course datapack (deleted with the C1/G1/G2 harness).
 */
public final class LabWorld {
    static final int SCHEMA_VERSION = 1;
    static final String MARKER = "mcb-lab-world.json";
    /** Half-width of the cleared box and the forceloaded square. */
    static final int CLEAR = 24;
    static final int CLEAR_BELOW = -20;
    static final int CLEAR_ABOVE = 20;
    /** The stone platform: its top layer is one below the origin, so a player stands at origin y. */
    static final int PLATFORM = 16;
    static final int PLATFORM_BOTTOM = -4;
    static final int PLATFORM_TOP = -1;
    /** No neighbour or shape updates and no drops from what is replaced, as in ArenaBuild. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final List<String> SETTINGS = List.of("time set noon", "weather clear",
            "gamerule minecraft:advance_time false", "gamerule minecraft:advance_weather false",
            "gamerule minecraft:spawn_mobs false");

    /**
     * The refusals 26.3's time and gamerule commands throw when the world already holds the value asked
     * for. The October datapack ran these settings from a function, which steps past a failing command;
     * here only these three are taken as done and every other refusal stops the server.
     */
    private static final Set<String> ALREADY_THERE = Set.of("commands.time.set.already_at_time_marker",
            "commands.time.set.already_at_time", "commands.gamerule.not_set");

    private LabWorld() {}

    /** True when a setting was refused only because the world already has it. */
    static boolean alreadyThere(CommandSyntaxException error) {
        return error.getRawMessage() instanceof Component message
                && message.getContents() instanceof TranslatableContents translatable
                && ALREADY_THERE.contains(translatable.getKey());
    }

    /** Parses {@code x,y,z}; a lab server without a valid origin does not start. */
    static int[] origin(String property) {
        if (property == null || property.isBlank()) throw new IllegalStateException("missing_lab_origin");
        String[] parts = property.split(",", -1);
        if (parts.length != 3) throw new IllegalStateException("invalid_lab_origin");
        int[] origin = new int[3];
        try {
            for (int i = 0; i < 3; i++) origin[i] = Integer.parseInt(parts[i].trim());
        } catch (NumberFormatException error) {
            throw new IllegalStateException("invalid_lab_origin");
        }
        if (origin[1] + CLEAR_BELOW < -64 || origin[1] + CLEAR_ABOVE > 319) throw new IllegalStateException("invalid_lab_origin");
        return origin;
    }

    /** Where lab bodies spawn and kits default to: on the platform, off the world spawn. */
    static Vec3 fixture(int[] origin) {
        return new Vec3(origin[0] - 9.5, origin[1], origin[2] - 11.5);
    }

    /** The block the lab world holds at an offset from the origin, inside the cleared box. */
    static boolean stone(int dx, int dy, int dz) {
        return Math.abs(dx) <= PLATFORM && Math.abs(dz) <= PLATFORM && dy >= PLATFORM_BOTTOM && dy <= PLATFORM_TOP;
    }

    static String marker(int[] origin) {
        var json = new JsonObject();
        json.addProperty("schema_version", SCHEMA_VERSION);
        var at = new com.google.gson.JsonArray();
        for (int v : origin) at.add(v);
        json.add("origin", at);
        return json.toString();
    }

    /** True when the marker names this schema and origin; anything else (absent, stale, unreadable) rebuilds. */
    static boolean built(String marker, int[] origin) {
        if (marker == null) return false;
        try {
            var json = JsonParser.parseString(marker).getAsJsonObject();
            var at = json.getAsJsonArray("origin");
            return json.get("schema_version").getAsInt() == SCHEMA_VERSION && at.size() == 3
                    && at.get(0).getAsInt() == origin[0] && at.get(1).getAsInt() == origin[1] && at.get(2).getAsInt() == origin[2];
        } catch (RuntimeException error) {
            return false;
        }
    }

    /** Builds the lab world unless the marker says it is there; returns whether it built. */
    static boolean ensure(MinecraftServer server, int[] origin) throws IOException {
        Path file = server.getWorldPath(LevelResource.ROOT).resolve(MARKER);
        String marker = Files.exists(file) ? Files.readString(file) : null;
        var level = server.overworld();
        int ox = origin[0], oy = origin[1], oz = origin[2];
        // Forced every start: the platform stays loaded for bodies even with nobody online.
        for (int cx = (ox - CLEAR) >> 4; cx <= (ox + CLEAR) >> 4; cx++)
            for (int cz = (oz - CLEAR) >> 4; cz <= (oz + CLEAR) >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunk(cx, cz);
            }
        if (built(marker, origin)) return false;
        var air = Blocks.AIR.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = -CLEAR; dx <= CLEAR; dx++)
            for (int dz = -CLEAR; dz <= CLEAR; dz++)
                for (int dy = CLEAR_BELOW; dy <= CLEAR_ABOVE; dy++) {
                    pos.set(ox + dx, oy + dy, oz + dz);
                    var want = stone(dx, dy, dz) ? stone : air;
                    if (level.getBlockState(pos) != want) level.setBlock(pos, want, FLAGS);
                }
        var source = server.createCommandSourceStack().withSuppressedOutput();
        var dispatcher = server.getCommands().getDispatcher();
        setting(dispatcher, source, "setworldspawn " + ox + " " + oy + " " + oz);
        for (String command : SETTINGS) setting(dispatcher, source, command);
        Path temporary = file.resolveSibling(MARKER + ".tmp");
        Files.writeString(temporary, marker(origin));
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    private static void setting(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source,
            String command) {
        try {
            dispatcher.execute(command, source);
        } catch (CommandSyntaxException error) {
            if (!alreadyThere(error))
                throw new IllegalStateException("lab_world_setting_failed: " + command + ": " + error.getMessage(), error);
        }
    }
}
