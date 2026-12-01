package com.vulpine.mcb.core.sim;

import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.SectionScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The block ids of the sections a scan has looked at, so that a wide scan reads a section without its blocks once. */
final class BlockIndex implements SectionScan.Sections {
    private static final int SIZE = 16;

    private final WorldView world;
    private final Map<Cell, Set<String>> palettes = new HashMap<>();

    BlockIndex(WorldView world) { this.world = world; }

    void changed(Cell cell, String now) {
        Set<String> palette = palettes.get(section(cell));
        if (palette != null) palette.add(BlockState.name(now));
    }

    void clear() { palettes.clear(); }

    @Override
    public SectionScan.Reader open(Cell section, Set<String> blocks) {
        Set<String> palette = palettes.computeIfAbsent(section, this::read);
        if (blocks.stream().noneMatch(palette::contains)) return null;
        return (x, y, z) -> {
            String state = world.state(new Cell(x, y, z));
            if (state == null) return null;
            String block = BlockState.name(state);
            return blocks.contains(block) ? block : null;
        };
    }

    private Set<String> read(Cell section) {
        Set<String> out = new HashSet<>();
        for (int x = 0; x < SIZE; x++) {
            for (int y = 0; y < SIZE; y++) {
                for (int z = 0; z < SIZE; z++) {
                    String state = world.state(new Cell(section.x() * SIZE + x, section.y() * SIZE + y, section.z() * SIZE + z));
                    if (state != null) out.add(BlockState.name(state));
                }
            }
        }
        return out;
    }

    private static Cell section(Cell c) {
        return new Cell(Math.floorDiv(c.x(), SIZE), Math.floorDiv(c.y(), SIZE), Math.floorDiv(c.z(), SIZE));
    }
}
