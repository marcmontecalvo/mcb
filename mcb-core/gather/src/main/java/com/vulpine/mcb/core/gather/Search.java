package com.vulpine.mcb.core.gather;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Where one body looks for sources it cannot see. Each missing source has its own ring of places still to
 * look from; a place visited is done for every source missing then, and one another body of the job looked from
 * in vain needs no second look. A source missed again after its last place is unfindable.
 *
 * <p>An ore that lies mostly at another height is looked for there first: straight below (or above) home, then in rings
 * at that height, and only then in the rings round home. Every step down there is dug, so those rings lie as far apart
 * as the body can see: what one look shows, the next one need not.
 */
final class Search {
    static final Set<String> MISSING = Set.of("no_source_in_view", "no_reachable_source", "no_animals_in_view", "animals_not_caught");

    private static final Set<String> NOT_SEEN = Set.of("no_source_in_view", "no_animals_in_view");

    /** It looks from where it came to look as long as it is this near. */
    private static final int STILL_THERE = 8;

    private final Body body;
    private final Searched searched;
    private final Cell home;
    private final int cap;
    private final int sight;
    private final List<Cell> rings;
    /** The places at the height of an ore: the cell itself is gone to, not the ground over or under it. */
    private final Set<Cell> atHeight = new HashSet<>();
    /** The sources looked for at a height of their own. */
    private final Set<String> heights = new HashSet<>();
    /** How far out each place lies, the ones at an ore's height before all others. */
    private final Map<Cell, Integer> order = new HashMap<>();
    private final Map<String, ArrayDeque<Cell>> queues = new LinkedHashMap<>();
    private final Map<String, String> reasons = new LinkedHashMap<>();
    private final Set<String> missingNow = new LinkedHashSet<>();

    /** Where it last came to look, and where it stood then. */
    private Cell place;
    private Cell stood;
    /** The place last given and the sources whose rings it was taken from, until the body is there or gives it up. */
    private Cell going;
    private Set<String> taken = Set.of();

    Search(Body body, Searched searched, Cell home, int cap, int sight) {
        this.body = body;
        this.searched = searched;
        this.home = home;
        this.cap = cap;
        this.sight = sight;
        this.rings = Explore.rings(home, cap);
        for (int i = 0; i < rings.size(); i++) order.put(rings.get(i), i / Explore.PER_RING);
    }

    void missed(String key, String reason) { missed(key, reason, OptionalInt::empty); }

    /** {@code height} is asked when the search for this source begins: where it lies, empty for where the body looks anyway. */
    void missed(String key, String reason, Supplier<OptionalInt> height) {
        missingNow.add(key);
        reasons.put(key, reason);
        boolean there = place != null && body.pose().distanceTo(stood) <= STILL_THERE;
        if (there && NOT_SEEN.contains(reason)) searched.inVain(key, place);
        queues.computeIfAbsent(key, ignored -> places(key, height.get()));
    }

    private ArrayDeque<Cell> places(String key, OptionalInt height) {
        var places = new LinkedHashSet<Cell>();
        if (height.isPresent() && cap > 0) {
            Cell centre = new Cell(home.x(), height.getAsInt(), home.z());
            var there = Explore.rings(centre, cap, 2 * sight);
            places.add(centre);
            places.addAll(there);
            order.put(centre, -there.size());
            for (int i = 0; i < there.size(); i++) order.put(there.get(i), i / Explore.PER_RING + 1 - there.size());
            atHeight.addAll(places);
            heights.add(key);
        }
        places.addAll(rings);
        return new ArrayDeque<>(places);
    }

    /** Whether the next place for this source is at the height of its ore. */
    boolean nextAtHeight(String key) {
        if (!missingNow.contains(key)) return false;
        var left = left(key);
        return !left.isEmpty() && atHeight(left.getFirst());
    }

    /** The body cannot dig to the height of this ore: it looks round home only. */
    void staysUp(String key) { queues.get(key).removeIf(atHeight::contains); }

    /** Whether this place is at the height of an ore, so that the body goes to the very height. */
    boolean atHeight(Cell place) { return atHeight.contains(place); }

    /** Whether this source's search began at a height of its own: what is left of it then is the ground round home. */
    boolean hadHeight(String key) { return heights.contains(key); }

    /** Not to be had from where the body now is. */
    boolean missing(String key) { return missingNow.contains(key); }

    /** Why the source cannot be had at all; null while it may still be found. */
    String unfindable(String key) {
        return missingNow.contains(key) && left(key).isEmpty() ? reasons.get(key) : null;
    }

    /** The next place to look for one of these sources from, now counted as visited. */
    Optional<Cell> next(Collection<String> wanted) {
        for (String key : wanted) {
            if (!missingNow.contains(key) || left(key).isEmpty()) continue;
            var left = left(key);
            var free = left.stream().filter(p -> !searched.another(body.id(), p)).toList();
            Cell point = nearest(free.isEmpty() ? List.copyOf(left) : free);
            taken = new LinkedHashSet<>();
            for (String other : missingNow) if (queues.get(other).remove(point)) taken.add(other);
            going = point;
            searched.going(body.id(), point);
            return Optional.of(point);
        }
        return Optional.empty();
    }

    /** The body goes to a place it was told of instead: none of the rings' places is under way. */
    void toldOf(Cell place) {
        going = null;
        taken = Set.of();
        searched.going(body.id(), place);
    }

    /** Another body of the job is on its way there. */
    boolean another(Cell place) { return searched.another(body.id(), place); }

    /** The nearest of those of the innermost ring there are any of: bodies that search together part that way. */
    private Cell nearest(List<Cell> points) {
        int ring = ring(points.getFirst());
        var here = body.pose();
        return points.stream().filter(p -> ring(p) == ring).min(Comparator.comparingDouble(here::distanceTo)).orElseThrow();
    }

    private int ring(Cell point) { return order.get(point); }

    private ArrayDeque<Cell> left(String key) {
        var queue = queues.get(key);
        queue.removeIf(point -> searched.seen(key, point));
        return queue;
    }

    /** The body looks from somewhere else now: what it missed may be in view. */
    void moved(Cell to, boolean arrived) {
        place = arrived ? to : null;
        stood = body.pose().cell();
        searched.there(body.id());
        missingNow.clear();
    }

    /** The body gave up the look it was going to before it began: it is going nowhere, and nothing was searched. */
    void gaveUp() { searched.there(body.id()); }

    /**
     * The walk to the place last given was cut short by something that says nothing of the place: it was never looked
     * from, so it goes back at the head of every ring it was taken from (it was of the innermost one there was) and
     * is tried again. What the body missed is still missed: it has not moved.
     */
    void kept() {
        searched.there(body.id());
        if (going == null) return;
        for (String key : taken) {
            var queue = queues.get(key);
            if (queue != null && !queue.contains(going)) queue.addFirst(going);
        }
        going = null;
        taken = Set.of();
    }

    /** The body came nearer the place last given and looks round from where it is; the place is still to be looked from. */
    void onTheWay() {
        kept();
        missingNow.clear();
    }

    void reset() {
        queues.clear();
        reasons.clear();
        heights.clear();
        missingNow.clear();
        going = null;
        taken = Set.of();
    }
}
