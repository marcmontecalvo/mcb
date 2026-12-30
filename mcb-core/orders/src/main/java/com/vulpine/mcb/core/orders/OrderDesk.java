package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Where every order to a companion comes in: a player's {@code /mcb}, a bot's model for a player in chat, and the host for
 * its API and MCP server. One place decides who may order what, checks the order, starts it as a job and keeps the job's
 * record. The jobs themselves are the job hub's. Ticked by the server; nothing here waits or starts a thread.
 */
public final class OrderDesk {
    /** Records of finished jobs kept for each bot. */
    static final int KEEP = 500;
    /** Ticks between two looks at the jobs. */
    private static final int LOOK_EVERY = 5;
    /** Looks at which a build goes on without its bot before it counts as gone: a death or a change of dimension is over by then. */
    private static final int LEFT_LOOKS = 20;
    private static final int KEY_MAX = 128;
    /** Blocks round the player in which "the chests here" are. */
    private static final int CHESTS_WITHIN = 16;
    /** Orders without an end of their own: they hold until somebody says otherwise, whatever happens to the body or the server. */
    private static final Set<String> STANDING = Set.of("follow", "guard");
    /** Being with somebody or somewhere: what a bot is called away for, not its work. */
    private static final Set<String> ERRANDS = Set.of("goto", "follow", "guard", "give");

    /** What the desk keeps of one bot. */
    private static final class Bot {
        final String name;
        List<Double> stood;
        double moved;
        String lastFailure;
        String chore;
        /** What it was told to do and was kept from by a stop or another order, to be taken up again. */
        List<Order> stopped = List.of();

        /** Some orders were cut short. A walk or a wait does not make it forget the work it was called away from. */
        void cut(List<Order> ended) {
            var told = ended.stream().filter(order -> !order.args.isEmpty()).toList(); // one the game gave has no order to repeat
            var work = told.stream().filter(order -> !ERRANDS.contains(order.intent)).toList();
            if (!work.isEmpty()) stopped = work;
            else if (!told.isEmpty() && stopped.stream().allMatch(order -> ERRANDS.contains(order.intent))) stopped = told;
        }

        Bot(String name, double now) {
            this.name = name;
            moved = now;
        }
    }

    private final World world;
    private final Drawings drawings;
    private final Supplier<Authority> authority;
    private final Supplier<String> ids;
    private final DoubleSupplier clock;
    private final BiConsumer<String, RuntimeException> onError;
    private final TeamTalk teamTalk;
    /** Every order on record by its id, the oldest first. */
    private final Map<String, Order> orders = new LinkedHashMap<>();
    /** By bot and key, the order already made for it. */
    private final Map<String, Order> keys = new HashMap<>();
    private final Map<String, Bot> bots = new HashMap<>();
    private long ticks;

    /**
     * @param ids     new job ids, none twice
     * @param clock   seconds since 1970
     * @param onError hears of a fault in here, with what it was about
     */
    public OrderDesk(World world, Drawings drawings, Supplier<Authority> authority, Supplier<String> ids, DoubleSupplier clock,
            BiConsumer<String, RuntimeException> onError) {
        this.world = world;
        this.drawings = drawings;
        this.authority = authority;
        this.ids = ids;
        this.clock = clock;
        this.onError = onError;
        teamTalk = new TeamTalk(world);
    }

    // ---- an order

    /**
     * Carries out one order. Never throws: {@code {ok: true, result}} or {@code {ok: false, error}}, the error in words for
     * whoever asked. A job's result is {@code {job}}, its record.
     *
     * @param key the same key again gives the job already made for it; may be null
     */
    public JsonObject call(Actor who, String bot, String intent, JsonObject args, String key) {
        try {
            if (!Intents.anyone(intent) && Intents.known(intent) && !authority.get().commands(who))
                throw new Refused("Not allowed: " + who.label() + " may not use " + intent + "; ask the bot's owner");
            var given = args == null ? new JsonObject() : args.deepCopy();
            // A planned boss fight is the operator's own: the lab orders it over the API, never a player or a model.
            var boss = intent.equals("attack") && who.source().equals("api") ? given.remove("boss") : null;
            if (boss != null && !Json.isBoolean(boss)) throw new Refused("boss must be true or false");
            var clean = Arguments.check(intent, given);
            if (Json.isTrue(boss)) clean.addProperty("boss", true);
            if (intent.equals("attack")) checkVictim(Json.text(Json.object(clean, "target"), "player"), bot, who);
            if (key != null && (key.isEmpty() || key.length() > KEY_MAX)) throw new Refused("key must be a string of 1 to " + KEY_MAX + " characters");
            return Json.of("ok", true, "result", carryOut(bot, intent, clean, who, key));
        } catch (Refused no) {
            return Json.of("ok", false, "error", no.getMessage());
        } catch (RuntimeException broken) {
            onError.accept(intent + " for " + bot, broken);
            return Json.of("ok", false, "error", "Internal error: " + broken.getClass().getSimpleName());
        }
    }

    /** Hitting a player takes more than commanding the bot: the operator, or somebody the config names. */
    private void checkVictim(String player, String bot, Actor who) {
        if (player == null) return;
        if (player.equalsIgnoreCase(bot)) throw new Refused("The bot cannot attack itself");
        if (!authority.get().attacksPlayers(who))
            throw new Refused("Not allowed: " + who.label() + " may not attack a player; only the bot's owner or an allowlisted player may");
    }

    private JsonObject carryOut(String bot, String intent, JsonObject args, Actor who, String key) {
        return switch (intent) {
            case "status" -> status(bot);
            case "stop" -> stop(bot);
            case "resume" -> resume(bot, who);
            case "say" -> say(bot, Json.text(args, "text"), Json.text(args, "to"));
            case "team_say" -> teamTalk.say(bot, Json.text(args, "text"));
            case "team_status" -> world.team(bot);
            case "tactic" -> Json.of("tactic", world.tactic(bot, args.isEmpty() ? null : args, who.label()));
            case "list_places" -> Json.of("places", world.places(bot));
            case "remember_place" -> Json.of("place", remember(bot, args, who));
            case "forget_place" -> {
                String name = Json.text(args, "name");
                if (!world.forget(bot, name)) throw new Refused("I don't know a place called '" + name + "'");
                yield Json.of("forgot", name);
            }
            case "defense" -> Json.of("defense", world.defense(bot, args));
            case "log_level" -> Json.of("level", world.logLevel(bot, Json.text(args, "level")));
            case "job_status" -> {
                var order = orders.get(Json.text(args, "job_id"));
                if (order == null) throw new Refused("No job " + Json.text(args, "job_id"));
                yield Json.of("job", order.toJson());
            }
            default -> Json.of("job", submit(bot, intent, args, who, key).toJson());
        };
    }

    /** "Here" is where the player who says it stands, not where the bot has got to. */
    private JsonObject remember(String bot, JsonObject args, Actor who) {
        var at = Json.has(args, "pos") ? args.getAsJsonArray("pos") : null;
        String dimension = Json.text(args, "dimension");
        if (at == null && who.player() && who.position() != null) {
            at = JobPlans.cellOf(who.position());
            dimension = world.dimension(who.name());
        }
        return world.remember(bot, Json.text(args, "name"), at, dimension);
    }

    private JsonObject say(String bot, String text, String to) {
        world.speak(bot, text, to);
        world.emit("bot_said", Json.of("name", bot, "text", text, "to", to));
        return Json.of("said", text, "to", to);
    }

    /** The chests a player means by "the materials are in the chests here": those round the player, or round the bot when nobody knows where that is. */
    private JsonArray shown(String bot, List<Double> near) {
        var chests = near == null ? new JsonArray() : world.chests(bot, near, CHESTS_WITHIN);
        if (chests.isEmpty()) throw new Refused("I see no chest within " + CHESTS_WITHIN + " blocks of you");
        return chests;
    }

    /** Where what is to be put away goes. */
    private JsonArray base(String bot) {
        var base = world.base(bot);
        if (base == null) throw new Refused("I have no base here. Stand where it is to be and name it: /mcb remember base");
        return base;
    }

    /** All it can do without, to put away. */
    private JsonObject spare(String bot) {
        var spare = world.spare(bot);
        if (spare.isEmpty()) throw new Refused("I carry nothing to put away");
        return Json.tree(spare).getAsJsonObject();
    }

    /** "Here" and "me" as what they are now: a job that is taken up again later means the same. */
    private void settle(String bot, String intent, JsonObject args, Actor who) {
        if (intent.equals("guard") && Json.yes(args, "here")) {
            var at = world.position(bot);
            if (at == null) throw Refused.away();
            args.remove("here");
            args.add("target", Json.of("pos", JobPlans.cellOf(at)));
        }
        if (intent.equals("give") && !Json.has(args, "player")) {
            if (!who.player() || who.name() == null) throw new Refused("give needs a player");
            args.addProperty("player", who.name());
        }
    }

    /** A new job, and what it brings with it. */
    private Order submit(String bot, String intent, JsonObject args, Actor who, String key) {
        boolean bring = Json.yes(args, "bring");
        if (bring && (!who.player() || who.name() == null)) throw new Refused("bring needs a player who asks; give it to them with give");
        var order = submit(bot, intent, args, who, key, null);
        if (bring && order.carrier == null) {
            var give = Json.of("item", args.get("item"), "count", args.get("count"), "player", who.name(), "when", "next");
            order.carrier = submit(bot, "give", give, who, null, null);
        }
        return order;
    }

    /**
     * One refused leaves the bot at what it was doing.
     *
     * @param hint where a player was last seen, for an order that is taken up again; null: where they ask from
     */
    private Order submit(String bot, String intent, JsonObject args, Actor who, String key, JsonArray hint) {
        String keyed = key == null ? null : same(bot) + " " + key;
        if (keyed != null && keys.containsKey(keyed)) return keys.get(keyed);
        if (intent.equals("help")) return help(bot, args, who, keyed, key);
        settle(bot, intent, args, who);
        var at = world.position(bot);
        var plan = JobPlans.of(intent, args, who, at == null ? null : JobPlans.cellOf(at), drawings);
        if (Json.yes(args, "chests")) {
            plan.payload().add("supply_chests", shown(bot, who.position() != null ? who.position() : at));
            plan.payload().addProperty("chests_here", true); // and those put here while it builds
        }
        if (intent.equals("store") || Json.yes(args, "store")) plan.payload().add("deliver", Json.of("base", base(bot)));
        if (intent.equals("store")) plan.payload().add("want", spare(bot));
        if (hint != null) plan.payload().add("hint", hint);
        String dimension = Json.has(args, "dimension") ? Json.text(args, "dimension") : world.dimension(bot);
        // a post is a spot in one dimension, wherever the body wakes up after a death
        if (intent.equals("guard") && Json.has(Json.object(args, "target"), "pos") && dimension != null) {
            args.addProperty("dimension", dimension);
            plan.payload().addProperty("dimension", dimension);
        }
        var order = new Order(ids.get(), bot, intent, args, who, key, plan, clock.getAsDouble());
        if (world.ready(bot) && (order.now() || waiting(bot).isEmpty())) send(order);
        if (order.now()) supersede(bot, order);
        if (keyed != null) keys.put(keyed, order);
        record(order);
        return order;
    }

    /** What it was at, and what it would have gone on with, is over: it has another order. */
    private void supersede(String bot, Order by) {
        var before = open(bot);
        bot(bot).cut(before);
        before.forEach(order -> finish(order, "cancelled", null, "replaced by " + by.id));
        world.keep(bot, STANDING.contains(by.intent) ? standing(by) : null);
    }

    /** An order as it is remembered. */
    private static JsonObject standing(Order order) {
        return Json.of("intent", order.intent, "args", order.args, "actor", order.who.toJson());
    }

    /** Takes up an order that outlived a death or the server: the same one, for the same player. */
    private void goOn(String bot) {
        if (!world.ready(bot) || !open(bot).isEmpty() || world.jobOf(bot) != null) return;
        var kept = world.kept(bot);
        if (kept == null) return;
        var asked = Actor.parse(kept.getAsJsonObject("actor"));
        var who = new Actor(asked.source(), asked.name(), asked.uuid(), null); // where they stood then says nothing now
        // nobody seen yet: it waits where it is until they come into sight
        var hint = kept.get("hint") instanceof JsonArray seen ? seen : JobPlans.cellOf(world.position(bot));
        try {
            submit(bot, Json.text(kept, "intent"), Json.object(kept, "args").deepCopy(), who, null, hint);
        } catch (RuntimeException no) { // tried once: it would be refused at every tick
            world.keep(bot, null);
            throw no;
        }
    }

    /** What the last stop ended, in its order: the first at once, the others behind it. */
    private JsonObject resume(String bot, Actor who) {
        var stopped = bot(bot).stopped;
        if (stopped.isEmpty()) throw new Refused("Nothing was stopped");
        var jobs = new JsonArray();
        for (var old : stopped) {
            var args = old.args.deepCopy();
            args.addProperty("when", jobs.isEmpty() ? "now" : "next");
            // a build whose place nobody named is where it was begun, not beside wherever the bot is now
            if (old.intent.equals("build") && old.plan.payload().has("origin")) args.add("origin", old.plan.payload().get("origin"));
            jobs.add(submit(bot, old.intent, args, who, null, null).toJson());
        }
        bot(bot).stopped = List.of(); // it is at it again; what this called it away from was the errand
        return Json.of("job", jobs.get(0), "jobs", jobs);
    }

    /**
     * The bot goes to work on another's build at once, or takes another part of the one it is on. The build stays one job: each bot on
     * it has a record of its own.
     */
    private Order help(String bot, JsonObject args, Actor who, String keyed, String key) {
        String wanted = Json.text(args, "whose"), part = asked(args), at = world.jobOf(bot);
        String job = build(bot, wanted);
        if (!world.ready(bot)) throw Refused.away();
        reach(() -> world.join(bot, job, part), "help");
        if (job.equals(at)) {
            var mine = open(bot).stream().filter(order -> order.job.equals(job)).findFirst().orElse(null);
            if (mine != null) {
                mine.args.addProperty("part", part);
                mine.told = null; // its part shows at the next look
                return mine;
            }
        }
        var order = new Order(orders.containsKey(job) ? ids.get() : job, job, bot, "help", args, who, key, JobPlans.of("help", args, who, null, drawings), clock.getAsDouble());
        order.sent = true;
        supersede(bot, order);
        if (keyed != null) keys.put(keyed, order);
        record(order);
        return order;
    }

    private static String asked(JsonObject args) {
        String part = Json.text(args, "part");
        return Arguments.ANYWHERE.equals(part) ? null : part;
    }

    /** The build that {@code wanted} is on, or with nobody named the bot's own, else the only one there is. */
    private String build(String bot, String wanted) {
        if (wanted != null) {
            String name = world.bots().stream().filter(wanted::equalsIgnoreCase).findFirst().orElse(null);
            if (name == null) throw new Refused("No bot " + wanted + "; here: " + String.join(", ", world.bots()));
            String job = world.jobOf(name);
            if (!building(job)) throw new Refused(name + " is not building anything");
            return job;
        }
        if (building(world.jobOf(bot))) return world.jobOf(bot);
        var all = world.bots().stream().map(world::jobOf).filter(this::building).distinct().toList();
        if (all.isEmpty()) throw new Refused("Nobody is building anything");
        if (all.size() > 1) throw new Refused("There is more than one build; say whose");
        return all.getFirst();
    }

    private boolean building(String job) {
        var there = job == null ? null : world.job(job);
        return there != null && "build".equals(Json.text(there, "kind")) && "RUNNING".equals(Json.text(there, "status"));
    }

    private void record(Order order) {
        orders.put(order.id, order);
        tell("job_queued", order, order.toJson());
        prune(order.bot);
    }

    private void send(Order order) {
        var request = order.plan.payload().deepCopy();
        request.addProperty("job_id", order.id);
        request.addProperty("kind", order.plan.kind());
        if (order.now()) request.addProperty("replace", true);
        else request.addProperty("when", "queue");
        reach(() -> world.start(order.bot, request), order.plan.kind());
        order.sent = true;
    }

    /** What the mod refuses, in words. */
    private static void reach(Runnable start, String what) {
        try {
            start.run();
        } catch (Refused away) {
            throw away;
        } catch (RuntimeException refused) {
            String why = refused.getMessage() == null ? refused.getClass().getSimpleName() : refused.getMessage();
            int colon = why.indexOf(':');
            throw new Refused("the " + what + " was refused: " + (colon < 0 ? why : why.substring(colon + 1).strip()));
        }
    }

    /**
     * Ends all a bot does and was going to: {@code {stopped: the running job, cancelled: [the others]}}. In a fight it means
     * stand still, and in bed get up, so the guard leaves it be for a while too.
     */
    public JsonObject stop(String bot) {
        var ended = open(bot);
        var guarding = world.guarding(bot);
        world.halt(bot);
        world.keep(bot, null);
        bot(bot).cut(ended);
        if (guarding.busy()) world.rest(bot);
        String running = null;
        var cancelled = new JsonArray();
        for (var order : ended) {
            if (order.running()) running = order.id;
            else cancelled.add(order.id);
            finish(order, "cancelled", spent(order, world.job(order.job)), "stopped");
        }
        return Json.of("stopped", running, "cancelled", cancelled);
    }

    /** A bot was taken out for good: what it still had to do ends with it. */
    public void gone(String bot) {
        open(bot).stream().filter(order -> !order.sent).forEach(order -> finish(order, "cancelled", null, "the bot left"));
        bots.remove(same(bot));
    }

    // ---- while the jobs run

    public void tick() {
        if (ticks++ % LOOK_EVERY != 0) return;
        for (String bot : world.bots()) {
            guarded("the jobs of " + bot, () -> {
                look(bot);
                takeUp(bot);
                sendWaiting(bot);
                goOn(bot);
            });
        }
        for (var order : orders.values().stream().filter(order -> order.open() && order.sent).toList())
            guarded("job " + order.id, () -> watch(order));
    }

    private void guarded(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException broken) {
            onError.accept(what, broken);
        }
    }

    private void look(String name) {
        var bot = bot(name);
        var at = world.position(name);
        if (at != null && !at.equals(bot.stood)) {
            bot.stood = at;
            bot.moved = clock.getAsDouble();
        }
    }

    /** A job the game gave the bot itself gets a record too, so that its status, a stop and a wait work like those of any. */
    private void takeUp(String bot) {
        String id = world.jobOf(bot);
        if (id == null || orders.values().stream().anyMatch(order -> order.job.equals(id) && order.bot.equalsIgnoreCase(bot))) return;
        var job = world.job(id);
        if (job == null || !"RUNNING".equals(Json.text(job, "status"))) return;
        String kind = Json.text(job, "kind");
        boolean taken = orders.containsKey(id); // another bot's: this one was put on it too
        var order = new Order(taken ? ids.get() : id, id, bot, taken ? "help" : kind, new JsonObject(), Actor.API, null, JobPlans.given(kind),
                clock.getAsDouble());
        order.sent = true;
        record(order);
    }

    /** What came while the bot had no body it could use. */
    private void sendWaiting(String bot) {
        if (!world.ready(bot)) return;
        for (var order : waiting(bot)) {
            try {
                send(order);
            } catch (Refused no) {
                finish(order, "failed", null, no.getMessage());
            }
        }
    }

    private void watch(Order order) {
        var job = world.job(order.job);
        if (job == null) {
            finish(order, "failed", null, "the mod lost track of the job");
            return;
        }
        String status = Json.text(job, "status");
        if (status.equals("QUEUED") || status.equals("PARKED")) return; // it waits for its turn, or for a body
        if (order.queued()) begin(order);
        var state = Json.object(job, "state");
        if (status.equals("RUNNING") && order.plan.kind().equals("build") && left(order)) return;
        var told = order.plan.telling().apply(state);
        if (order.plan.kind().equals("build")) told.addProperty("part", BuildPlans.part(state, world.bodyId(order.bot)));
        if (!told.equals(order.told)) {
            order.told = told;
            progress(order, told);
        }
        if (!status.equals("RUNNING")) conclude(order, status, state);
    }

    /** The build goes on and the bot, back on its feet, is no longer on it: the job let it go. */
    private boolean left(Order order) {
        boolean without = world.ready(order.bot) && !order.job.equals(world.jobOf(order.bot));
        order.without = without ? order.without + 1 : 0;
        if (order.without < LEFT_LOOKS) return false;
        finish(order, "failed", null, "I am off the build; the others go on");
        return true;
    }

    /** The bots a build was given to besides its own. That one cannot come stops nothing. */
    private void recruit(Order order) {
        if (!(order.args.get("helpers") instanceof JsonArray names)) return;
        boolean all = names.asList().stream().anyMatch(name -> name.getAsString().equalsIgnoreCase(Commands.ALL));
        for (String bot : world.bots()) {
            if (bot.equalsIgnoreCase(order.bot) || !all && names.asList().stream().noneMatch(name -> name.getAsString().equalsIgnoreCase(bot))) continue;
            try {
                help(bot, Json.of("whose", order.bot, "when", "now"), order.who, null, null);
            } catch (Refused no) {
                announce(order.bot, bot + " can't help: " + no.getMessage());
            }
        }
    }

    private void begin(Order order) {
        order.begin(clock.getAsDouble());
        if (STANDING.contains(order.intent)) world.keep(order.bot, standing(order));
        tell("job_started", order, order.toJson());
        String level = Json.text(order.args, "log");
        if (level != null) guarded("the log level of " + order.bot, () -> {
            String before = world.logLevel(order.bot, null);
            world.logLevel(order.bot, level);
            order.levelBefore = before;
        });
        if (order.plan.notice() != null) announce(order.bot, order.plan.notice());
        if (order.intent.equals("build")) {
            if (asked(order.args) != null) guarded("the part of " + order.bot, () -> world.join(order.bot, order.job, asked(order.args)));
            recruit(order);
        }
    }

    private void progress(Order order, JsonObject next) {
        if (!order.advance(next, clock.getAsDouble())) return;
        var data = Json.of("id", order.id, "intent", order.intent, "args", order.args, "actor", order.who.toJson(), "progress", order.progress());
        tell("job_progress", order, data.deepCopy());
    }

    private void conclude(Order order, String status, JsonObject state) {
        boolean stopping = status.equals("CANCELLED") && "server_stopping".equals(Json.text(state, "reason"));
        if (STANDING.contains(order.intent) && (stopping || "no_bodies".equals(why(status, state)))) {
            var kept = world.kept(order.bot);
            if (kept != null && state.get("last_seen") instanceof JsonArray seen) {
                kept.add("hint", seen);
                world.keep(order.bot, kept);
            }
            finish(order, "cancelled", null, "interrupted; I go on with it when I am back");
            return;
        }
        if (STANDING.contains(order.intent)) world.keep(order.bot, null);
        if (status.equals("CANCELLED")) { // by a stop, or by what took the body from it
            finish(order, "cancelled", spent(order, Json.of("state", state)), "stopped");
            return;
        }
        if (order.helps()) order.lead = orders.values().stream().noneMatch(other -> other != order && other.job.equals(order.job)
                && (other.open() || other.lead || !other.helps() && !other.cancelled()));
        String why = why(status, state);
        if ("no_bodies".equals(why)) {
            finish(order, "failed", spent(order, Json.of("state", state)), "died");
            return;
        }
        try {
            var at = world.position(order.bot);
            var result = order.plan.ending().apply(new JobPlan.End(state, why, at == null ? null : JobPlans.cellOf(at)));
            if (why == null) finish(order, "succeeded", result, null);
            else finish(order, "failed", null, why);
        } catch (Refused shortOf) {
            finish(order, "failed", spent(order, Json.of("state", state)), shortOf.getMessage());
        }
    }

    /** Why a job that is over did not reach its aim, or null when it did. */
    static String why(String status, JsonObject state) {
        if (status.equals("DONE")) return null;
        for (String key : List.of("reason", "stop", "error")) {
            String why = Json.text(state, key);
            if (why != null && !why.isEmpty()) return why;
        }
        return status.toLowerCase(Locale.ROOT);
    }

    private static JsonObject spent(Order order, JsonObject job) {
        return order.plan.spent() == null || job == null || !order.sent ? null : order.plan.spent().apply(Json.object(job, "state"));
    }

    private void finish(Order order, String how, JsonObject result, String error) {
        order.end(how, result, error, clock.getAsDouble());
        if (how.equals("failed")) bot(order.bot).lastFailure = order.intent + ": " + error;
        if (order.levelBefore != null) guarded("the log level of " + order.bot, () -> world.logLevel(order.bot, order.levelBefore));
        tell("job_finished", order, order.toJson());
    }

    /** The host hears of every step of a job; the bot itself of those a player gave it. */
    private void tell(String type, Order order, JsonObject data) {
        world.emit("order", Json.of("bot", order.bot, "type", type, "job", data));
        if (order.who.player() && (type.equals("job_progress") || type.equals("job_finished"))) world.news(order.bot, type, data);
    }

    // ---- what the guard does with the body meanwhile

    /** A guard's event ({@code defense}, {@code sleep}, {@code chore} and their ends): the bot says why it leaves its job. */
    public void guard(String bot, String type, JsonObject data) {
        guarded("the guard of " + bot, () -> {
            var running = open(bot).stream().filter(Order::running).findFirst().orElse(null);
            switch (type) {
                case "defense" -> {
                    String reason = Json.text(data, "reason");
                    if (reason != null && !reason.isEmpty()) interrupted(bot, running, reason, "defending", reason);
                }
                case "sleep" -> interrupted(bot, running, "going to bed", "sleeping", "in a bed");
                case "defense_end", "sleep_end" -> { if (running != null) running.told = null; } // its own stage shows again
                case "chore" -> bot(bot).chore = Json.has(data, "title") ? Json.text(data, "title") : Json.text(data, "device");
                case "chore_end" -> {
                    String outcome = Json.text(data, "outcome");
                    if (outcome != null && !outcome.isEmpty()) announce(bot, Json.text(data, "title") + ": " + outcome);
                }
                default -> { }
            }
        });
    }

    private void interrupted(String bot, Order running, String said, String stage, String detail) {
        announce(bot, said);
        if (running != null) progress(running, Json.of("stage", stage, "detail", detail));
    }

    /** Says a sentence to everybody. That nobody hears it stops nothing. */
    private void announce(String bot, String text) {
        String line = Character.toUpperCase(text.charAt(0)) + text.substring(1) + ".";
        try {
            say(bot, line.length() <= Arguments.SAY_MAX ? line : line.substring(0, Arguments.SAY_MAX - 3) + "...", null);
        } catch (Refused away) {
            // It has no body to speak with.
        }
    }

    // ---- how it is

    private JsonObject status(String name) {
        var bot = bot(name);
        var out = Json.of("bot", name);
        world.look(name).entrySet().forEach(row -> out.add(row.getKey(), row.getValue()));
        var running = open(name).stream().filter(Order::running).findFirst().orElse(null);
        var queue = new JsonArray();
        open(name).stream().filter(Order::queued).forEach(order -> queue.add(order.brief()));
        var guarding = world.guarding(name);
        out.add("job", running == null ? null : running.toJson());
        out.add("queue", queue);
        out.addProperty("last_failure", bot.lastFailure);
        out.add("defense", Json.of("active", guarding.defending(), "resting", guarding.resting()));
        out.addProperty("sleeping", guarding.sleeping());
        out.add("tactic", world.position(name) == null ? null : world.tactic(name, null, null));
        out.addProperty("explanation", new Explained(running, queue.size(), guarding, bot.chore, bot.lastFailure, world.position(name), bot.moved)
                .at(clock.getAsDouble()));
        return out;
    }

    // ---- the records

    private Bot bot(String name) { return bots.computeIfAbsent(same(name), key -> new Bot(name, clock.getAsDouble())); }

    private static String same(String name) { return name.toLowerCase(Locale.ROOT); }

    private List<Order> open(String bot) {
        return orders.values().stream().filter(order -> order.open() && order.bot.equalsIgnoreCase(bot)).toList();
    }

    private List<Order> waiting(String bot) { return open(bot).stream().filter(order -> !order.sent).toList(); }

    private void prune(String bot) {
        var over = new ArrayList<>(orders.values().stream().filter(order -> !order.open() && order.bot.equalsIgnoreCase(bot)).toList());
        for (var old : over.subList(0, Math.max(0, over.size() - KEEP))) {
            orders.remove(old.id);
            keys.values().remove(old);
        }
    }
}
