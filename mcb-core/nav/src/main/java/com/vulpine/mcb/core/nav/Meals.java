package com.vulpine.mcb.core.nav;

import com.vulpine.mcb.core.body.Action;

/**
 * What a walk may do about hunger while it waits to heal: ask whether the body carries anything it
 * can eat, and eat one item (the body's own {@code eat()} action, polled until it settles).
 */
public interface Meals {
    boolean hasFood();

    Action eat();
}
