package com.vulpine.mcb.core.redstone;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.creative.Airways;
import com.vulpine.mcb.core.creative.FlyThenUse;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.job.WalkThenAct;
import com.vulpine.mcb.core.reach.ReachWorld;
import com.vulpine.mcb.core.redstone.purpose.Proof;
import com.vulpine.mcb.core.redstone.purpose.Purpose;
import com.vulpine.mcb.core.redstone.purpose.Scene;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Bodies find out whether the machines of a build do what they are for ({@link Proof}), one body to a machine. */
final class PurposeTrials {
    /** The same failure twice is the end of it. */
    private static final int TRIES = 2;
    /** Slots of a hopper cart. */
    private static final int HOPPER = 5;
    /** So close to a spawner a body stands: that makes mobs while a player is within 16 blocks, and a body in the air drifts a little. */
    private static final int BESIDE = 12;

    /** These leave something in the pipes when their trial is over. */
    private static final Set<Purpose.Kind> TRAILS = Set.of(Purpose.Kind.SMELTER, Purpose.Kind.MOVER);

    /** One body at one machine. */
    private final class Trial {
        final Body body;
        final int which;
        final Proof proof;
        Task task;
        Action hand;
        /** What it looked up to know which slots are free. */
        List<SlotItem> inside;
        boolean suspended;
        int failures;
        /** The other half of the double chest it is about, once nobody got at the one that was meant. */
        Cell half;

        Trial(Body body, int which) {
            this.body = body;
            this.which = which;
            this.proof = purposes.get(which).trial().begin(scene);
        }

        /** False when it is over. */
        boolean tick(long tick) {
            Proof.Turn turn = proof.turn();
            if (turn != null && !suspended) act(turn, tick);
            proof.tick();
            return !proof.over();
        }

        private void act(Proof.Turn turn, long tick) {
            if (task == null) {
                String lacks = lacks(turn);
                if (lacks != null) {
                    proof.failed("nobody carries " + lacks);
                    return;
                }
                task = way(turn);
            }
            Task.Status now = task.tick(tick);
            if (now == Task.Status.RUNNING) return;
            String why = task.reason();
            Action done = hand;
            task = null;
            hand = null;
            if (now == Task.Status.FAILED) {
                inside = null;
                if (++failures >= TRIES) {
                    failures = 0;
                    half = half == null ? otherHalf(turn) : null;
                    if (half == null) proof.failed(why);
                }
                return;
            }
            // a cart that is only put on its track may be off at once: it is not looked for again
            boolean loads = turn.items().keySet().stream().anyMatch(item -> !item.endsWith("minecart"));
            if (turn.act() == Proof.Act.PUT && loads && inside == null && (body.creative() || rail(turn))) {
                // now it knows which slots are free
                inside = rail(turn) ? done.fixture().map(Fixture::slots).orElse(List.of()) : done.inside().orElse(List.of());
                if (!rail(turn) && free(turn.cell(), turn.items()) == null) {
                    inside = null;
                    failures = 0;
                    proof.failed(Proof.NO_ROOM);
                }
                return;
            }
            failures = 0;
            inside = null;
            half = null;
            proof.done(held(turn, done));
        }

        /** Its lid shows both halves, whichever is clicked; null for one that has none, or when single slots of the one are to be filled. */
        private Cell otherHalf(Proof.Turn turn) {
            return switch (turn.act()) {
                case LOOK, TAKE -> BoxSlots.otherHalf(turn.cell(), world::state).orElse(null);
                case PUT -> body.creative() ? null : BoxSlots.otherHalf(turn.cell(), world::state).orElse(null);
                default -> null;
            };
        }

        private Cell place(Proof.Turn turn) {
            return half != null ? half : turn.cell();
        }

        private List<SlotItem> held(Proof.Turn turn, Action done) {
            if (turn.act() == Proof.Act.USE || turn.act() == Proof.Act.THROW || turn.act() == Proof.Act.HATCH || turn.act() == Proof.Act.STAND) return List.of();
            if (rail(turn)) return done.fixture().map(Fixture::slots).orElse(List.of());
            if (done.inside().isPresent()) return done.inside().get();
            List<SlotItem> out = new ArrayList<>();
            done.items().forEach((item, n) -> {
                if (n > 0) out.add(new SlotItem(out.size(), item, n));
            });
            return out;
        }

        /** What a body in survival would have to carry and does not. */
        private String lacks(Proof.Turn turn) {
            if (body.creative() || turn.act() == Proof.Act.USE || turn.act() == Proof.Act.LOOK || turn.act() == Proof.Act.TAKE) return null;
            // a bottle of water is not just any potion, and a box with somebody's things in it is no empty one
            Inventory bag = body.inventory(), carried = bag.keyed(bag.stacks().stream().map(Inventory.Stack::key).collect(Collectors.toSet()));
            return turn.items().entrySet().stream().filter(e -> carried.count(e.getKey()) < e.getValue()).map(e -> e.getValue() + " " + e.getKey()).findFirst().orElse(null);
        }

        private Task way(Proof.Turn turn) {
            boolean thrown = turn.act() == Proof.Act.THROW, flies = body.creative() && blocks != null;
            Function<Body, Action> act = b -> hand = deed(b, turn);
            if (flies) {
                if (turn.act() == Proof.Act.STAND) return new FlyThenUse(body, turn.cell(), blocks, act).by(airways).within(BESIDE);
                // an egg is used on top of the block, so the body looks into the cell over it
                if (turn.act() == Proof.Act.HATCH) return new FlyThenUse(body, turn.cell().offset(0, 1, 0), blocks, act).by(airways).over();
                FlyThenUse way = new FlyThenUse(body, place(turn), blocks, act).by(airways);
                return thrown ? way.over() : rail(turn) ? way.near() : way;
            }
            if (turn.act() == Proof.Act.STAND) return new WalkThenAct(body, Goal.near(turn.cell(), BESIDE), rules, act);
            if (rail(turn)) return new WalkThenAct(body, new Goal.Reach(turn.cell().offset(0, 1, 0), Goal.Purpose.HANG, "up", Set.of()), rules, act);
            // what is thrown into water over a hopper is thrown from where one gets at that hopper
            Cell at = thrown ? turn.cell().offset(0, -1, 0) : place(turn);
            return new WalkThenAct(body, Goal.reachToUse(at, Set.of()), rules, act);
        }

        private Action deed(Body b, Proof.Turn turn) {
            Cell c = place(turn);
            if (rail(turn)) return ride(b, turn);
            return switch (turn.act()) {
                case USE -> b.useBlock(c, null);
                case LOOK -> look(b, c);
                case TAKE -> b.container(c, Body.ContainerOp.WITHDRAW, turn.items());
                case THROW -> b.drop(turn.items(), c);
                case HATCH -> hatch(b, c.offset(0, 1, 0), turn.items().keySet().iterator().next());
                case STAND -> there();
                case PUT -> !b.creative() ? b.container(c, Body.ContainerOp.DEPOSIT, turn.items()) : inside == null ? b.fill(c, List.of()) : b.fill(c, free(c, turn.items()));
            };
        }

        /** With the body's own op for it: a click with an egg on a hopper or a chest would open that. */
        private Action hatch(Body b, Cell spot, String egg) {
            return b.hatch(new Animal(egg.substring(0, egg.length() - "_spawn_egg".length()), spot, null), spot);
        }

        /** It only had to come. */
        private Action there() {
            ActionHandle done = new ActionHandle();
            done.done("");
            return done;
        }

        private boolean rail(Proof.Turn turn) {
            return (turn.act() == Proof.Act.PUT || turn.act() == Proof.Act.LOOK) && BlockState.name(String.valueOf(world.state(turn.cell()))).endsWith("rail");
        }

        /** Into the cart that stands there; one that is among the items is put there first. */
        private Action ride(Body b, Proof.Turn turn) {
            Map<String, Integer> load = new LinkedHashMap<>(turn.items());
            List<Fixture> there = scene.entities().fixtures(turn.cell());
            String cart = there == null ? null : there.stream().filter(Fixture::cart).map(Fixture::type).findFirst().orElse(null);
            for (String item : turn.items().keySet()) {
                if (!item.endsWith("minecart")) continue;
                load.remove(item);
                if (cart == null) cart = item;
            }
            // it rolled on while the body was on its way
            if (cart == null) return ActionHandle.failed("no_cart", "the minecart is not there any more");
            List<SlotItem> slots = inside == null ? List.of() : free(load, 0, cart.equals("minecraft:hopper_minecart") ? HOPPER : BoxSlots.SINGLE);
            if (slots == null) return ActionHandle.failed(Proof.NO_ROOM, "the minecart is full");
            return b.furnish(new Fixture(cart, turn.cell(), null, null, 0, null, 0, Map.of(), slots));
        }

        /** A chest is looked into by its lid, which shows both halves of a double one. */
        private Action look(Body b, Cell c) {
            return BlockState.name(String.valueOf(world.state(c))).endsWith("chest") ? b.container(c, Body.ContainerOp.PEEK, Map.of()) : b.fill(c, List.of());
        }

        private List<SlotItem> free(Cell c, Map<String, Integer> items) {
            String state = String.valueOf(world.state(c));
            return free(items, BlockState.name(state).equals("minecraft:brewing_stand") ? -1 : 0, BoxSlots.inside(state));
        }

        /**
         * The items on top of the same, or in slots where nothing is; null when there is no room for all of them.
         *
         * @param slots how many it has
         * @param first the first of them that takes anything; -1 for a brewing stand, whose last two slots are for what is brewed and what heats it
         */
        private List<SlotItem> free(Map<String, Integer> items, int first, int slots) {
            Map<Integer, SlotItem> has = new HashMap<>();
            inside.forEach(s -> has.put(s.slot(), s));
            List<SlotItem> out = new ArrayList<>();
            for (var item : items.entrySet()) {
                int most = GamePack.vanilla().items().stackSize(ItemKey.id(item.getKey())), left = item.getValue();
                int slot = first >= 0 ? first : item.getKey().equals("minecraft:blaze_powder") ? 4 : ItemKey.id(item.getKey()).endsWith("potion") ? 0 : 3;
                for (; left > 0 && slot < slots; slot++) {
                    SlotItem there = has.get(slot);
                    if (there != null && !there.key().equals(item.getKey())) continue;
                    int before = there == null ? 0 : there.count(), more = Math.min(left, most - before);
                    if (more <= 0) continue;
                    SlotItem now = new SlotItem(slot, item.getKey(), before + more);
                    has.put(slot, now);
                    out.add(now);
                    left -= more;
                }
                if (left > 0) return null;
            }
            return out;
        }
    }

    private final List<Purpose> purposes;
    private final WalkRules rules;
    private final Scene scene;
    private final WorldView world;
    private final Supplier<ReachWorld> blocks;
    private final Airways airways;
    private final List<Integer> waiting = new ArrayList<>();
    private final Map<Integer, Proof> proofs = new LinkedHashMap<>();
    private final Map<String, Trial> trials = new LinkedHashMap<>();

    /**
     * @param plan   the cells of the build: nobody digs or builds in them on the way
     * @param slow   it waits for what has to grow, too
     * @param blocks the world as a flying body reads it
     * @param airways the ways through the build for one
     */
    PurposeTrials(List<Purpose> purposes, Set<Cell> plan, Scene scene, boolean slow, Supplier<ReachWorld> blocks, Airways airways) {
        this.purposes = purposes;
        this.rules = WalkRules.OPEN.withProtected(plan);
        this.scene = scene;
        this.world = scene.world();
        this.blocks = blocks;
        this.airways = airways;
        for (int i = 0; i < purposes.size(); i++) if (purposes.get(i).trial() != null && (slow || !purposes.get(i).slow())) waiting.add(i);
        // what is smelted or carried goes on through the machines beside it, into the box that another one is to fill
        waiting.sort(Comparator.comparing(i -> TRAILS.contains(purposes.get(i).kind())));
    }

    /** One tick of all of them; false when every machine had its turn. */
    boolean tick(List<Body> bodies, Set<String> suspended, long tick) {
        for (Body body : bodies) {
            if (trials.containsKey(body.id()) || suspended.contains(body.id())) continue;
            Integer next = waiting.stream().filter(this::apart).findFirst().orElse(null);
            if (next == null) break;
            waiting.remove(next);
            Trial trial = new Trial(body, next);
            trials.put(body.id(), trial);
            proofs.put(next, trial.proof);
        }
        for (Iterator<Trial> it = trials.values().iterator(); it.hasNext();) {
            Trial trial = it.next();
            boolean held = suspended.contains(trial.body.id());
            if (held && !trial.suspended) trial.task = null;
            trial.suspended = held;
            if (!trial.tick(tick)) it.remove();
        }
        return !trials.isEmpty() || !waiting.isEmpty();
    }

    /** Nobody tries anything at the same place: one trial would see what the other does. */
    private boolean apart(int which) {
        Box box = purposes.get(which).box().grow(2);
        return trials.values().stream().map(t -> purposes.get(t.which).box()).noneMatch(other -> meet(box, other));
    }

    private static boolean meet(Box a, Box b) {
        return a.min().x() <= b.max().x() && b.min().x() <= a.max().x() && a.min().y() <= b.max().y() && b.min().y() <= a.max().y()
            && a.min().z() <= b.max().z() && b.min().z() <= a.max().z();
    }

    /** What a body that leaves had begun starts anew with the next one that is free. */
    void leave(String bodyId) {
        Trial gone = trials.remove(bodyId);
        if (gone == null) return;
        if (gone.task != null) gone.task.cancel();
        proofs.remove(gone.which);
        waiting.addFirst(gone.which);
    }

    void cancel() {
        trials.values().forEach(t -> {
            if (t.task != null) t.task.cancel();
        });
    }

    /** For every machine what it is for, and once that is known whether it does that; {@code null} for what nobody can tell. */
    static List<Map<String, Object>> report(List<Purpose> purposes, PurposeTrials trials) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < purposes.size(); i++) {
            Purpose p = purposes.get(i);
            Proof proof = trials == null ? null : trials.proofs.get(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("at", Circuits.list(p.box().min()));
            row.put("to", Circuits.list(p.box().max()));
            row.put("is", p.kind().toString());
            row.put("what", p.what());
            row.put("because", p.because());
            row.put("works", proof == null || !proof.over() || proof.verdict() == Proof.Verdict.UNSURE ? null : proof.verdict() == Proof.Verdict.WORKS);
            row.put("saw", proof != null && proof.over() ? proof.saw() : p.trial() == null ? p.why() : p.slow() ? "it has to grow first, and nobody waited" : "not tried");
            out.add(row);
        }
        return out;
    }
}
