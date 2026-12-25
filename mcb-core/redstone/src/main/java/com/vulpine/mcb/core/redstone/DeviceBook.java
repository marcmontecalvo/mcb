package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The devices that bots built and where they stand, for whoever is asked to run one ({@link RunDeviceJob}). All bodies
 * share it. Thread-safe; the listener runs outside the lock.
 */
public final class DeviceBook {
    /** {@code into}: the chest that what it makes was taken to last, or null. */
    private record Entry(String dimension, Standing device, Cell into) {}

    private final List<Entry> entries = new ArrayList<>();
    private volatile Runnable onChange = () -> {};

    /** Called after every add or remove (not after {@link #load}). */
    public void onChange(Runnable listener) {
        onChange = listener;
    }

    /** Writes down a device that stands now; what stood in any of its cells before is gone. */
    public void add(String dimension, Standing device) {
        put(new Entry(dimension, device, null));
        onChange.run();
    }

    private synchronized void put(Entry entry) {
        entries.removeIf(e -> e.dimension.equals(entry.dimension) && meet(e.device.box(), entry.device.box()));
        entries.add(entry);
    }

    private static boolean meet(Box a, Box b) {
        return a.min().x() <= b.max().x() && b.min().x() <= a.max().x() && a.min().y() <= b.max().y() && b.min().y() <= a.max().y()
                && a.min().z() <= b.max().z() && b.min().z() <= a.max().z();
    }

    public void remove(String dimension, Standing device) {
        synchronized (this) {
            entries.removeIf(e -> e.dimension.equals(dimension) && e.device.equals(device));
        }
        onChange.run();
    }

    /** What the device makes is taken to that chest from now on, also by a bot that empties it unasked ({@link FarmChores}). */
    public void takenTo(String dimension, Standing device, Cell into) {
        synchronized (this) {
            int at = 0;
            while (at < entries.size() && !(entries.get(at).dimension.equals(dimension) && entries.get(at).device.equals(device))) at++;
            if (at == entries.size() || into.equals(entries.get(at).into)) return;
            entries.set(at, new Entry(dimension, device, into));
        }
        onChange.run();
    }

    /** Where what the device makes was taken to last, or null. */
    synchronized Cell into(String dimension, Standing device) {
        return entries.stream().filter(e -> e.dimension.equals(dimension) && e.device.equals(device)).map(Entry::into).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** The devices of the dimension that go on making something by themselves, the nearest first. */
    synchronized List<Standing> farms(String dimension, Cell from) {
        return entries.stream().filter(e -> e.dimension.equals(dimension)).map(Entry::device).filter(d -> d.device().farm())
                .sorted(Comparator.comparingLong((Standing d) -> d.origin().distanceSquared(from))).toList();
    }

    /** The nearest device of that id in the dimension, or null. */
    public synchronized Standing nearest(String dimension, String id, Cell from) {
        return entries.stream().filter(e -> e.dimension.equals(dimension) && e.device.device().id().equals(id)).map(Entry::device)
                .min(Comparator.comparingLong(d -> d.origin().distanceSquared(from))).orElse(null);
    }

    /** What somebody who asks for a device that is not there is told. */
    synchronized String unknown(String dimension, String id) {
        String known = entries.stream().filter(e -> e.dimension.equals(dimension)).map(e -> e.device)
                .sorted(Comparator.comparing(Standing::origin)).map(Standing::toString).collect(Collectors.joining(", "));
        return "I know of no " + id + " here; I know " + (known.isEmpty() ? "none at all" : known);
    }

    /** All of them as plain data, for a file: what {@link #load} reads back. */
    public synchronized Map<String, Object> save() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Entry e : entries) {
            Map<String, Object> row = new LinkedHashMap<>(e.device.save());
            row.put("dimension", e.dimension);
            if (e.into != null) row.put("into", List.of(e.into.x(), e.into.y(), e.into.z()));
            rows.add(row);
        }
        return Map.of("version", 1, "devices", rows);
    }

    /** Restores what {@link #save} wrote (numbers may be doubles, as a JSON reader gives them). An entry it cannot read is left out. */
    public void load(Map<String, ?> saved) {
        if (!(saved.get("devices") instanceof List<?> rows)) return;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map) || !(map.get("dimension") instanceof String dimension)) continue;
            Map<String, Object> entry = new LinkedHashMap<>();
            map.forEach((name, value) -> entry.put(String.valueOf(name), value));
            try {
                put(new Entry(dimension, Standing.read(entry), entry.containsKey("into") ? JobPayload.cell(entry.get("into"), "into") : null));
            } catch (IllegalArgumentException unreadable) {
                // a device this version has no drawing of
            }
        }
    }
}
