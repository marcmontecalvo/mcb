package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.nav.Meals;
import net.minecraft.core.component.DataComponents;

/**
 * nav's {@link Meals} over one live body: a walk waiting to heal eats through the body's own {@code eat} op (the very
 * code {@link LiveBody#eat} and an admin request run), so what it eats and how long it takes is that op's business.
 */
final class LiveMeals implements Meals {
    /** The main inventory, where {@code eat} looks. */
    private static final int MAIN_SLOTS = 36;

    private final BodyRuntime runtime;

    LiveMeals(BodyRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public boolean hasFood() {
        var p = runtime.player();
        if (p == null) return false;
        for (int i = 0; i < MAIN_SLOTS; i++) if (p.getInventory().getItem(i).get(DataComponents.FOOD) != null) return true;
        return false;
    }

    @Override
    public Action eat() {
        var handle = new ActionHandle();
        runtime.jobOp("eat", new JsonObject(), handle);
        return handle;
    }
}
