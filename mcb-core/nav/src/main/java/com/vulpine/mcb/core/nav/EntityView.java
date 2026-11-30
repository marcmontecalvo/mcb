package com.vulpine.mcb.core.nav;

import java.util.List;

/** Living entities and players within radius of a point, the asking body excluded, sorted by uuid. */
public interface EntityView {
    List<Entity> near(double x, double y, double z, double radius);
}
