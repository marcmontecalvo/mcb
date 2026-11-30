package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.world.Cell;

/**
 * A cell to break: a wrong block in a template cell, or a scaffold that would be sealed in.
 *
 * @param canopyLeaf     a leaf where the template wants air: broken last (the tree may still hold it up)
 * @param sealedFoothold one of the job's own scaffolds that the build is about to close in
 */
public record BreakCell(Cell cell, boolean canopyLeaf, boolean sealedFoothold) {}
