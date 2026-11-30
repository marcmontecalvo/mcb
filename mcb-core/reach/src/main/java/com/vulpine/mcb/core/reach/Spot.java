package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.Cell;

/**
 * A standing cell for a goal: the feet cell, standable by RouteGeometry or a scaffolding tower top.
 * {@code walk} is the edit-free walking cost from the body (steps; -1: not reachable on foot from
 * where it stands), {@code sound}: the goal still works from eyes 0.15 off the cell centre (the
 * motor stops within 0.2 of it), {@code covers}: cover cells also placed from here,
 * {@code claimed}: another body holds the stand claim (ranked after unclaimed spots).
 */
public record Spot(Cell stand, int walk, boolean sound, int covers, boolean claimed) {}
