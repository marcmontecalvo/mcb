package com.vulpine.mcb.core.build.site;

import com.vulpine.mcb.core.world.Cell;

/**
 * Whether a cell has a solid face to stand on or click, judged by its real collision boxes (seagrass under a
 * pond is not REPLACEABLE by name yet has nothing to click: run 20261117T031430547551Z, 63 no_support_face fills).
 * Where no such knowledge exists the planner passes null and judges by name.
 */
@FunctionalInterface
public interface FaceTest {
    /** True when the cell has a solid face. */
    boolean hasFace(Cell cell);
}
