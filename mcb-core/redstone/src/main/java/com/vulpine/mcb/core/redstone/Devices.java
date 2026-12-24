package com.vulpine.mcb.core.redstone;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The devices bots know how to build: one drawing each, in {@code mcb/devices/<id>.json}. Every one has a GameTest in mcb-lab. */
public final class Devices {
    private static final List<String> IDS = List.of("repeater_clock", "button_dispenser", "iron_door", "piston_door", "item_sorter");
    private static final Map<String, Device> READ = new ConcurrentHashMap<>();

    private Devices() {}

    /** From the simplest up. */
    public static List<String> ids() {
        return IDS;
    }

    /** @throws IllegalArgumentException {@code unknown_device: <id>}, with those there are */
    public static Device get(String id) {
        if (!IDS.contains(id)) throw new IllegalArgumentException("unknown_device: " + id + ", there are " + String.join(", ", IDS));
        return READ.computeIfAbsent(id, Devices::read);
    }

    private static Device read(String id) {
        try (InputStream in = Devices.class.getResourceAsStream("/mcb/devices/" + id + ".json")) {
            if (in == null) throw new IllegalStateException("no drawing of " + id);
            return Device.parse(id, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
