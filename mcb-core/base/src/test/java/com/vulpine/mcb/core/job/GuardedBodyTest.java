package com.vulpine.mcb.core.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** The body as a route sees it (D8): free when no stop holds it, refused with {@code body_on_stop} while one does. */
class GuardedBodyTest {
    private final List<String> reached = new ArrayList<>();
    private final List<String> conflicts = new ArrayList<>();
    private StopTicket held;

    /** A body that records every call that reaches it; objects come back null, booleans false. */
    private Body plain() {
        return (Body) Proxy.newProxyInstance(Body.class.getClassLoader(), new Class<?>[] {Body.class}, (p, m, a) -> {
            reached.add(m.getName());
            if (m.getName().equals("toString")) return "plain-body";
            if (m.getName().equals("id")) return "bot";
            return m.getReturnType() == boolean.class ? (Object) false : null;
        });
    }

    private StopTicket ticket(String kind) {
        StopRequest request = StopRequest.of(kind, "k", "x", Urgency.NOW, (body, tick) -> null);
        return (StopTicket) Proxy.newProxyInstance(StopTicket.class.getClassLoader(), new Class<?>[] {StopTicket.class}, (p, m, a) -> {
            if (m.getName().equals("request")) return request;
            return null;
        });
    }

    private GuardedBody view() {
        Body plain = plain();
        return new GuardedBody(() -> plain, () -> held, (stop, action) -> conflicts.add(action));
    }

    private static final Map<String, Function<Body, Object>> ACTIONS = actions();

    private static Map<String, Function<Body, Object>> actions() {
        Map<String, Function<Body, Object>> m = new java.util.LinkedHashMap<>();
        m.put("goTo", b -> b.goTo(null, null));
        m.put("breakBlock", b -> b.breakBlock(null, null));
        m.put("placeBlock", b -> b.placeBlock(null, null));
        m.put("useBlock", b -> b.useBlock(null, null));
        m.put("container", b -> b.container(null, Body.ContainerOp.PEEK, Map.of()));
        m.put("furnace", b -> b.furnace(null, null));
        m.put("craft", b -> b.craft("r", 1, null));
        m.put("equip", b -> b.equip("sword"));
        m.put("fight", b -> b.fight(null));
        m.put("useEntity", b -> b.useEntity("cow", "bucket"));
        m.put("drop", b -> b.drop(Map.of(), null));
        m.put("eat", b -> b.eat("bread"));
        m.put("drink", b -> b.drink("water"));
        m.put("throwPotion", b -> b.throwPotion("p", "i", null));
        m.put("escape", b -> b.escape(null));
        m.put("wear", Body::wear);
        return m;
    }

    @Test
    void everyActionReachesTheBodyWhenNoStopHasIt() {
        GuardedBody guarded = view();
        for (var action : ACTIONS.entrySet()) {
            reached.clear();
            assertNull(action.getValue().apply(guarded), action.getKey());
            assertEquals(List.of(action.getKey()), reached, action.getKey());
        }
        assertTrue(conflicts.isEmpty());
    }

    @Test
    void everyActionFailsBodyOnStopWhileAStopHasTheBodyAndTheBodyIsNeverTouched() {
        GuardedBody guarded = view();
        held = ticket("give");
        for (var action : ACTIONS.entrySet()) {
            reached.clear();
            Action refused = (Action) action.getValue().apply(guarded);
            assertNotNull(refused, action.getKey());
            assertEquals(Action.Status.FAILED, refused.status(), action.getKey());
            assertEquals(BodyAgenda.BODY_ON_STOP, refused.reason(), action.getKey());
            assertTrue(reached.isEmpty(), action.getKey());
        }
        assertEquals(List.copyOf(ACTIONS.keySet()), conflicts, "each refusal is reported with the action it was");
    }

    @Test
    void theSecondCraftFormIsRefusedToo() {
        GuardedBody guarded = view();
        assertNull(guarded.craft("r", 1, null, Map.of()));
        held = ticket("take");
        Action refused = guarded.craft("r", 1, null, Map.of());
        assertEquals(BodyAgenda.BODY_ON_STOP, refused.reason());
        assertEquals(List.of("craft"), conflicts);
    }

    @Test
    void aRedirectAndACancelFromTheRouteDoNothingWhileAStopHasTheBody() {
        GuardedBody guarded = view();
        assertFalse(guarded.redirect(null));
        guarded.cancel();
        assertEquals(List.of("redirect", "cancel"), reached);

        held = ticket("give");
        reached.clear();
        assertFalse(guarded.redirect(null));
        guarded.cancel();
        assertTrue(reached.isEmpty(), "neither reaches the body the stop is using");
        assertTrue(conflicts.isEmpty(), "they are silent, not conflicts");
    }

    @Test
    void readsPassThroughEvenWhileAStopHasTheBody() {
        GuardedBody guarded = view();
        held = ticket("give");
        assertEquals("bot", guarded.id());
        assertNull(guarded.pose());
        assertNull(guarded.inventory());
        assertNull(guarded.vitals());
        assertFalse(guarded.inWater());
        assertFalse(guarded.footedToBreak());
        assertFalse(guarded.busy());
        assertEquals("plain-body", guarded.toString());
        assertTrue(conflicts.isEmpty());
    }

    @Test
    void theViewNeedsItsThreeParts() {
        Body plain = plain();
        assertThrows(NullPointerException.class, () -> new GuardedBody(null, () -> null, (s, a) -> { }));
        assertThrows(NullPointerException.class, () -> new GuardedBody(() -> plain, null, (s, a) -> { }));
        assertThrows(NullPointerException.class, () -> new GuardedBody(() -> plain, () -> null, null));
    }
}
