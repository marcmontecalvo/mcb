package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;

/**
 * The click a placement would make: the block clicked ({@code source}), its face that is hit and
 * the hit point, as BodyBuild.place aims. {@code sneak} is false only for the scaffolding item's
 * column and bridge clicks (ScaffoldingBlockItem reads the sneak key); every other place is sneaked.
 */
public record Click(Cell source, Face face, Vec hit, boolean sneak) {}
