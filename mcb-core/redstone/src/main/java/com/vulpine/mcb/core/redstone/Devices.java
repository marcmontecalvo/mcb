package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.job.JobPayload;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** The devices bots know how to build: one drawing each, in {@code mcb/devices/<id>.json}. Every one has a GameTest in mcb-lab. */
public final class Devices {
    private static final List<String> IDS = List.of("repeater_clock", "button_dispenser", "iron_door", "piston_door", "item_sorter", "sorting_system", "sugar_cane_farm", "kelp_farm",
            "smelter", "combination_lock", "push_button_door", "item_elevator", "piston_door_3x3", "piston_door_5x5", "piston_door_6x6", "piston_door_8x8",
            "floor_door_6x14", "railgun");
    private static final Map<String, String> READ = new ConcurrentHashMap<>();

    private Devices() {}

    /** From the simplest up. */
    public static List<String> ids() {
        return IDS;
    }

    /** The device as it is drawn. */
    public static Device get(String id) {
        return get(id, Map.of());
    }

    /**
     * The device for the items in {@code with} in place of those in its drawing ({@link Device#with}).
     *
     * @throws IllegalArgumentException {@code unknown_device: <id>}, with those there are, or what is wrong with an item
     */
    public static Device get(String id, Map<String, String> with) {
        if (!IDS.contains(id)) throw new IllegalArgumentException("unknown_device: " + id + ", there are " + String.join(", ", IDS));
        return Device.parse(id, READ.computeIfAbsent(id, Devices::read), with);
    }

    /** The device a job asks for: its {@code device}, and {@code with: {name: item}}, which may be left out. */
    public static Device asked(Map<String, Object> payload) {
        try {
            Map<String, String> with = new TreeMap<>();
            if (payload.containsKey("with")) JobPayload.object(payload.get("with"), "with").forEach((name, item) -> with.put(name, String.valueOf(item)));
            return get(JobPayload.text(payload, "device"), with);
        } catch (IllegalArgumentException wrong) {
            throw wrong.getMessage().startsWith("bad_request") ? wrong : JobPayload.bad("device: " + wrong.getMessage());
        }
    }

    private static String read(String id) {
        try (InputStream in = Devices.class.getResourceAsStream("/mcb/devices/" + id + ".json")) {
            if (in == null) throw new IllegalStateException("no drawing of " + id);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
