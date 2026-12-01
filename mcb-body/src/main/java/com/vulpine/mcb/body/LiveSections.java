package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.SectionScan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The loaded chunks of a level for {@link SectionScan}: a section whose palette holds none of the wanted blocks is
 * passed over without reading its cells, and a cell is compared by its block, never by its id's text. Never loads a
 * chunk. Server thread only.
 */
final class LiveSections implements SectionScan.Sections {
    private final ServerLevel level;
    /** The blocks of the last search, by identity; a search opens hundreds of sections for the same ones. */
    private Set<String> ids = Set.of();
    private Map<Block, String> wanted = Map.of();

    LiveSections(ServerLevel level) { this.level = level; }

    @Override
    public SectionScan.Reader open(Cell section, Set<String> blocks) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(section.x(), section.z());
        if (chunk == null || section.y() < level.getMinSectionY() || section.y() > level.getMaxSectionY()) return null;
        var of = resolve(blocks);
        var cells = chunk.getSection(chunk.getSectionIndexFromSectionY(section.y()));
        if (cells.hasOnlyAir() || !cells.maybeHas(state -> of.containsKey(state.getBlock()))) return null;
        var at = new BlockPos.MutableBlockPos();
        return (x, y, z) -> of.get(chunk.getBlockState(at.set(x, y, z)).getBlock());
    }

    private Map<Block, String> resolve(Set<String> blocks) {
        if (blocks.equals(ids)) return wanted;
        var found = new IdentityHashMap<Block, String>();
        for (String id : blocks) {
            var key = Identifier.tryParse(id);
            if (key != null) BuiltInRegistries.BLOCK.getOptional(key).ifPresent(block -> found.put(block, id));
        }
        ids = Set.copyOf(blocks);
        wanted = found;
        return found;
    }
}
