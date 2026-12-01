package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;

/** What a ray from an eye meets first: the block, the face it enters by and the point on it. */
public record Look(Cell cell, Face face, Vec point) {}
