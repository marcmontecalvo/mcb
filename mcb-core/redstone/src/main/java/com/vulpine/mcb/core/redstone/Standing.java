package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.build.rules.Placement;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A device where it stands: built at {@code origin}, turned and mirrored as its build was. */
public record Standing(Device device, Cell origin, int rotation, boolean mirror) {
    /** What a request says: {@code device}, {@code with?}, {@code origin}, {@code rotation?} and {@code mirror?}; {@code bad_request: <field>} when it does not. */
    public static Standing read(Map<String, ?> payload) {
        Map<String, Object> asked = Map.copyOf(payload);
        Device device = Devices.asked(asked);
        int rotation = JobPayload.whole(asked.getOrDefault("rotation", 0), "rotation", 0, 270);
        if (rotation % 90 != 0) throw JobPayload.bad("rotation");
        if (!(asked.getOrDefault("mirror", false) instanceof Boolean mirror)) throw JobPayload.bad("mirror");
        return new Standing(device, JobPayload.cell(asked.get("origin"), "origin"), rotation, mirror);
    }

    /** The same as plain data, which {@link #read} takes. */
    public Map<String, Object> save() {
        return Map.of("device", device.id(), "with", device.with(), "origin", List.of(origin.x(), origin.y(), origin.z()), "rotation", rotation, "mirror", mirror);
    }

    /** Where a named part is. */
    public Cell at(String part) {
        return device.at(origin, rotation, mirror).apply(part);
    }

    /** All the cells of its drawing. */
    public Box box() {
        Cell size = device.size();
        Cell turned = new Placement(origin, size.x(), size.y(), size.z(), rotation / 90, mirror).size();
        return Box.of(origin, origin.offset(turned.x() - 1, turned.y() - 1, turned.z() - 1));
    }

    /** Where parts move or something comes out: nobody stands there. */
    Set<Cell> clear() {
        Set<Cell> out = new LinkedHashSet<>();
        for (String part : device.parts().keySet()) out.add(at(part));
        return out;
    }

    /** Nobody digs or builds in the device on the way round it. */
    WalkRules rules() {
        Set<Cell> cells = new LinkedHashSet<>();
        box().forEach(cells::add);
        return WalkRules.OPEN.withProtected(cells);
    }

    @Override
    public String toString() {
        return device.id() + " at " + origin.text();
    }
}
