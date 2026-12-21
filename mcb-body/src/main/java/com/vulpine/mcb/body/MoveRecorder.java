package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.MoveScript;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/**
 * Records the live body into the shared {@link MoveScript} format (docs/MOVEMENT_RULES.md): the controls that were
 * held for each server tick (as {@link CarpetBodyAdapter#controls} received them) and the state the tick ended in.
 * It can also play a list of held controls itself, one entry per tick, so a check does not need a motor to move the body.
 * The same file replays through the simulator ({@code MoveReplay}) and names the first tick where they differ.
 */
final class MoveRecorder {
    /** One stretch of the playlist: the same held keys for {@code ticks} server ticks. */
    record Step(int ticks, MoveScript.Held held) {}

    private final MoveScript.Header header;
    private final List<MoveScript.Row> rows = new ArrayList<>();
    private final List<MoveScript.Held> playlist = new ArrayList<>();
    private final Path path;
    private int played;
    private final boolean playing;

    private MoveRecorder(MoveScript.Header header, Path path, List<MoveScript.Held> playlist) {
        this.header = header;
        this.path = path;
        this.playlist.addAll(playlist);
        this.playing = !playlist.isEmpty();
    }

    /** Begins a recording at the body's feet: the header holds the start state and the blocks around it (air left out). */
    static MoveRecorder start(ServerPlayer player, JsonObject request, List<MoveScript.Held> playlist) {
        int radius = request.has("radius") ? request.get("radius").getAsInt() : 12;
        int down = request.has("down") ? request.get("down").getAsInt() : 4;
        int up = request.has("up") ? request.get("up").getAsInt() : 6;
        String file = request.get("path").getAsString();
        var world = new LiveWorld((net.minecraft.server.level.ServerLevel) player.level());
        var at = player.blockPosition();
        var fills = new ArrayList<MoveScript.Fill>();
        for (int y = at.getY() - down; y <= at.getY() + up; y++) {
            for (int z = at.getZ() - radius; z <= at.getZ() + radius; z++) {
                int runStart = 0;
                String run = null;
                for (int x = at.getX() - radius; x <= at.getX() + radius + 1; x++) {
                    String state = x > at.getX() + radius ? null : solid(world.state(new Cell(x, y, z)));
                    if (run != null && !run.equals(state)) {
                        fills.add(new MoveScript.Fill(runStart, y, z, x - 1, y, z, run));
                    }
                    if (state != null && !state.equals(run)) runStart = x;
                    run = state;
                }
            }
        }
        var v = player.getDeltaMovement();
        var p = player.position();
        var begin = new MoveScript.Start(p.x, p.y, p.z, player.getYRot(), player.onGround(), v.x, v.y, v.z);
        var header = new MoveScript.Header("26.3", "26.3", 0L, begin, fills, request.has("note") ? request.get("note").getAsString() : null, gear(player));
        return new MoveRecorder(header, Path.of(file), playlist);
    }

    /** What the body wears and how frozen it is as the move begins, so a replay starts as cold and as shod. */
    static MoveScript.Gear gear(ServerPlayer player) {
        var frost = LiveSense.frost(player);
        return new MoveScript.Gear(frost.leatherBoots(), frost.ticksFrozen());
    }

    /** Air is the default of a replayed world; an unloaded cell is left out too. */
    private static String solid(String state) {
        if (state == null) return null;
        String name = BlockState.name(state);
        return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air") ? null : state;
    }

    boolean playing() { return playing && played < playlist.size(); }

    /** The controls to hold for the next tick (null once the playlist has run out). */
    MoveScript.Held next() { return playing() ? playlist.get(played++) : null; }

    /** The recorded tick's held controls and the state the tick ended in. */
    void sample(ServerPlayer player, MoveScript.Held held) {
        var v = player.getDeltaMovement();
        var p = player.position();
        String pose = player.isVisuallyCrawling() || player.isSwimming() ? "SWIMMING" : player.isShiftKeyDown() ? "CROUCHING" : "STANDING";
        rows.add(new MoveScript.Row(rows.size(), held, new MoveScript.Seen(p.x, p.y, p.z, v.x, v.y, v.z,
                player.onGround(), pose, player.isSprinting(), LiveSense.frost(player).ticksFrozen())));
    }

    /** True once a played list has been sampled to its end. */
    boolean finished() { return playing && played >= playlist.size() && rows.size() >= playlist.size(); }

    int ticks() { return rows.size(); }

    Path write() throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            new MoveScript(header, rows).write(out);
        }
        return path;
    }
}
