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
import java.util.LinkedHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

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
        var begin = new MoveScript.Start(p.x, p.y, p.z, player.getYRot(), player.onGround(), v.x, v.y, v.z, player.getXRot());
        var header = new MoveScript.Header("26.3", "26.3", 0L, begin, fills, request.has("note") ? request.get("note").getAsString() : null, gear(player), setup(player));
        return new MoveRecorder(header, Path.of(file), playlist);
    }

    /** What the body wears and how frozen it is as the move begins, so a replay starts as cold and as shod. */
    static MoveScript.Gear gear(ServerPlayer player) {
        var frost = LiveSense.frost(player);
        return new MoveScript.Gear(frost.leatherBoots(), frost.ticksFrozen());
    }

    private static int level(ServerPlayer player, ResourceKey<Enchantment> key, EquipmentSlot slot) {
        return player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(key)
                .map(h -> EnchantmentHelper.getItemEnchantmentLevel(h, player.getItemBySlot(slot))).orElse(0);
    }

    /** The scene beyond blocks: elytra worn, enchantments, food, fall already taken, effects and stance, so a replay starts the same. */
    static MoveScript.Setup setup(ServerPlayer player) {
        var effects = new LinkedHashMap<String, Integer>();
        var ticks = new LinkedHashMap<String, Integer>();
        effect(effects, ticks, "speed", player.getEffect(MobEffects.SPEED));
        effect(effects, ticks, "slowness", player.getEffect(MobEffects.SLOWNESS));
        effect(effects, ticks, "jump_boost", player.getEffect(MobEffects.JUMP_BOOST));
        effect(effects, ticks, "levitation", player.getEffect(MobEffects.LEVITATION));
        effect(effects, ticks, "slow_falling", player.getEffect(MobEffects.SLOW_FALLING));
        effect(effects, ticks, "dolphins_grace", player.getEffect(MobEffects.DOLPHINS_GRACE));
        effect(effects, ticks, "blindness", player.getEffect(MobEffects.BLINDNESS));
        effect(effects, ticks, "resistance", player.getEffect(MobEffects.RESISTANCE));
        return new MoveScript.Setup(player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA),
                level(player, Enchantments.DEPTH_STRIDER, EquipmentSlot.FEET), level(player, Enchantments.RIPTIDE, EquipmentSlot.MAINHAND),
                level(player, Enchantments.FEATHER_FALLING, EquipmentSlot.FEET), player.getFoodData().getFoodLevel(),
                // A live crawl always comes from the pose not fitting, which the replay works out itself; the flag
                // means "forced for the whole replay" and would keep the body down after it left the gap.
                player.fallDistance, effects, false,
                level(player, Enchantments.SOUL_SPEED, EquipmentSlot.FEET), level(player, Enchantments.SWIFT_SNEAK, EquipmentSlot.LEGS), ticks);
    }

    private static void effect(java.util.Map<String, Integer> into, java.util.Map<String, Integer> ticks, String name,
                               net.minecraft.world.effect.MobEffectInstance effect) {
        if (effect == null) return;
        into.put(name, effect.getAmplifier());
        if (!effect.isInfiniteDuration()) ticks.put(name, effect.getDuration());
    }

    /** Air is the default of a replayed world; an unloaded cell is left out too. */
    private static String solid(String state) {
        if (state == null) return null;
        String name = BlockState.name(state);
        return name.equals("minecraft:air") || name.equals("minecraft:cave_air") || name.equals("minecraft:void_air") ? null : state;
    }

    boolean playing() { return playing && played < playlist.size(); }

    /** The controls to hold for the next tick (null once the playlist has run out). */
    MoveScript.Held next() { return last = playing() ? playlist.get(played++) : last; }

    private MoveScript.Held last;

    /** The recorded tick's held controls and the state the tick ended in. */
    void sample(ServerPlayer player, MoveScript.Held held) {
        var v = player.getDeltaMovement();
        var p = player.position();
        if (playing && last != null) held = last; // the playlist's own row keeps its tilt and item action
        String pose = player.isAutoSpinAttack() ? "SPIN_ATTACK" : player.isFallFlying() ? "FALL_FLYING" : player.isVisuallyCrawling() || player.isSwimming() ? "SWIMMING" : player.isShiftKeyDown() ? "CROUCHING" : "STANDING";
        rows.add(new MoveScript.Row(rows.size(), held, new MoveScript.Seen(p.x, p.y, p.z, v.x, v.y, v.z,
                player.onGround(), pose, player.isSprinting(), LiveSense.frost(player).ticksFrozen(), (double) player.getHealth(),
                (double) player.fallDistance, (double) player.getXRot())));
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
