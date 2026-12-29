package com.vulpine.mcb.core.combat;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.combat.UsePicker.Foe;
import com.vulpine.mcb.core.combat.UsePicker.Held;
import com.vulpine.mcb.core.combat.UsePicker.Kind;
import com.vulpine.mcb.core.combat.UsePicker.Self;
import com.vulpine.mcb.core.combat.UsePicker.Use;
import com.vulpine.mcb.core.consume.Hunger;
import com.vulpine.mcb.core.item.ItemFacts;
import com.vulpine.mcb.core.world.Entity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The food and potions of a fight for one body: what the moment calls for ({@link UsePicker#decide}), started on the
 * body, its marks kept ({@link Marks}) and a refused use not asked again at once. The body does one action at a time,
 * so a use is started by {@link #consume} or {@link #recover}, held by the caller as its pending action and handed back
 * to {@link #settle} once it is done. Time is in ticks.
 */
public final class Medic {
    /** A use the body refused is not tried again sooner (5 s). */
    public static final long USE_RETRY_TICKS = 100;

    /** What makes two uses the same one for a refusal. */
    private record Key(Kind kind, String item, String potion, ThrowAt at) {
        static Key of(Use use) {
            return new Key(use.kind(), use.item(), use.potion(), use.at());
        }
    }

    private final Body body;
    private final ItemFacts facts;
    private final Marks marks;
    private final Hunger hunger;
    private final Map<Key, Long> refused = new HashMap<>();
    private Action pending;
    private Use use;
    private boolean meal;

    public Medic(Body body, ItemFacts facts, Marks marks) {
        this.body = Objects.requireNonNull(body, "body");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.marks = Objects.requireNonNull(marks, "marks");
        this.hunger = new Hunger(body, facts);
    }

    /** The use started and not yet settled; null when none runs, or when what runs is a plain meal. */
    public Use use() {
        return use;
    }

    /**
     * Eats, drinks or throws what the moment calls for. Returns the started action, which the caller holds and passes to
     * {@link #settle}, or null: nothing is held, nothing suits, the same use was refused less than
     * {@link #USE_RETRY_TICKS} ago, or the body is busy with something else.
     *
     * @param foes the hostiles in sight (their distance is taken here), nearest first or not
     * @param friends where players stand that a harmful splash must not reach ({@link #friends})
     * @throws IllegalStateException while an earlier use is not settled
     */
    public Action consume(List<Foe> foes, List<Point> friends, long now) {
        idle();
        if (body.busy()) return null;
        List<Held> items = Held.of(body.inventory(), facts);
        if (items.isEmpty()) return null;
        Self me = Self.of(body.vitals(), body.pose()).wearing(body.armor());
        Use next = UsePicker.decide(me, items, UsePicker.ranged(foes, me.at()), marks.active(now), friends);
        if (next == null || refused.getOrDefault(Key.of(next), Long.MIN_VALUE) > now) return null;
        pending = start(next);
        use = next;
        meal = false;
        return pending;
    }

    /**
     * The squad medic's splash for a mate ({@link UsePicker#mateHeal}). Returns the started action, held and settled as one
     * from {@link #consume}, or null when there is none to throw.
     */
    public Action support(Squad.Heal heal, long now) {
        idle();
        Use next = supporting(heal, now);
        if (next == null || body.busy()) return null;
        pending = start(next);
        use = next;
        meal = false;
        return pending;
    }

    /** Whether {@link #support} has a splash for this mate now, asked while the body fights. */
    public boolean canSupport(Squad.Heal heal, long now) {
        return supporting(heal, now) != null;
    }

    private Use supporting(Squad.Heal heal, long now) {
        if (heal == null) return null;
        Use next = UsePicker.mateHeal(Held.of(body.inventory(), facts), heal.hurt(), heal.mate(), heal.at(), marks.active(now));
        return next == null || refused.getOrDefault(Key.of(next), Long.MIN_VALUE) > now ? null : next;
    }

    /**
     * No foe at hand: uses what the moment calls for ({@link #consume}), else eats as hunger does
     * ({@link Hunger#due}). Returns the started action, or null when nothing was started.
     */
    public Action recover(long now) {
        Action started = consume(List.of(), List.of(), now);
        if (started != null || body.busy()) return started;
        String food = hunger.due(now);
        if (food == null) return null;
        hunger.attempt(food, now);
        pending = body.eat(food);
        use = null;
        meal = true;
        return pending;
    }

    /**
     * The action {@link #consume} or {@link #recover} returned is done. A success marks its effects from this end (a drink
     * takes 1.6 s) and forgets any refusal of it; a failure is remembered for {@link #USE_RETRY_TICKS}.
     *
     * @return the use as a job step ({@link #step}); null for a meal eaten as hunger calls for
     * @throws IllegalArgumentException when it is not the pending action, or is still running
     */
    public Map<String, Object> settle(Action action, long now) {
        if (action != pending) throw new IllegalArgumentException("not the pending use: " + action);
        if (!action.status().terminal()) throw new IllegalArgumentException("still running");
        Use done = use;
        boolean ok = action.status() == Action.Status.DONE;
        pending = null;
        use = null;
        if (meal) {
            meal = false;
            if (ok) hunger.ate();
            return null;
        }
        if (ok) {
            marks.record(done, now);
            refused.remove(Key.of(done));
        } else {
            refused.put(Key.of(done), now + USE_RETRY_TICKS);
        }
        return step(done, action);
    }

    /** The use with how it went: its summary, then {@code ok} and the {@code reason} it was refused for ("" when it was not). */
    public static Map<String, Object> step(Use use, Action action) {
        Map<String, Object> out = new LinkedHashMap<>(use.summary());
        out.put("ok", action.status() == Action.Status.DONE);
        out.put("reason", action.reason());
        return out;
    }

    /**
     * A use given up (the body was taken for something else, and its action is cancelled by whoever took it): no mark, no
     * refusal, nothing pending. Hunger's own retry pause for a meal stays.
     */
    public void forget() {
        pending = null;
        use = null;
        meal = false;
    }

    /** The health a fight breaks off at: {@link UsePicker#fightFloor} for what is held now, against these foes. */
    public int fightFloor(List<Foe> foes, int floor) {
        return UsePicker.fightFloor(Self.of(body.vitals(), body.pose()).wearing(body.armor()), Held.of(body.inventory(), facts), foes, floor);
    }

    /**
     * Where the players in sight stand, but the {@code foe} (by uuid, null for none), the team match's {@code enemies}
     * (by uuid) and the bot itself ({@code bot}, its body id): no harmful splash breaks beside them. Other bots count:
     * they are player entities too.
     */
    public static List<Point> friends(List<Entity> seen, String foe, Set<String> enemies, String bot) {
        List<Point> out = new ArrayList<>();
        for (Entity e : seen) {
            if (!TargetPicker.PLAYER.equals(e.type()) || e.uuid().equals(foe) || enemies.contains(e.uuid())
                    || bot.equals(e.bodyId())) continue;
            out.add(new Point(e.x(), e.y(), e.z()));
        }
        return out;
    }

    private void idle() {
        if (pending != null) throw new IllegalStateException("a use is not settled");
    }

    /** How a use maps to a body action: eat, drink or throw. */
    private Action start(Use u) {
        return switch (u.kind()) {
            case EAT -> body.eat(u.item());
            case DRINK -> body.drink(u.potion());
            case THROW -> body.throwPotion(u.potion(), u.item(), u.at());
        };
    }
}
