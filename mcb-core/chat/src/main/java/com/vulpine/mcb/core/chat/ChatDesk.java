package com.vulpine.mcb.core.chat;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The bots' ears and mouths in chat: decides who a line is for, stops at once on a stop word, and lets each
 * addressed bot answer through its model. Ticked by the server; nothing here waits or starts a thread.
 */
public final class ChatDesk {
    /** How long each further bot named in one line waits for the one before it, so it sees what that one took on. */
    public static final long HANDOFF_MS = 8_000;
    /** How long a tool may take before the model is told it did not answer. */
    public static final long TOOL_MS = 15_000;
    /** How much room chat the model is shown. */
    public static final int ROOM_CHARS = 1_200;
    static final String STOPPED = "Stopped.";
    static final String REFUSED = "Sorry, I only stop for my owner.";

    /** The game, by the names players know the bots by. */
    public interface World {
        /** How the bot is doing, for its model. */
        Map<String, Object> status(String bot);
        /** Says a line in public chat; what is said comes back through {@link ChatDesk#said}. */
        void say(String bot, String text);
        /** Ends everything the bot is doing, now. */
        void stop(String bot);
        /** What the bot is working on, or null. */
        String job(String bot);
        /** The team somebody plays on, or null. */
        String teamOf(String name);
        /** The bot's team as its board shows it ({team, members, plan}); empty without one. */
        Map<String, Object> team(String bot);
        /** The living foes of somebody in a match, nearest first, each with the words people use for it ({@link TeamWord#of}). */
        Map<String, List<String>> foes(String name);
        /** Gives the bot the order {@code by} called for, until another replaces it. */
        void order(String bot, TeamWord call, String by);
        void teamNote(String team, String sender, String text, String channel);
        /** Tells the host: {@code chat_tool} asks it to run a tool, {@code chat_turn} is a line for the log. */
        void emit(String type, Map<String, Object> data);
    }

    /**
     * What a line means before anybody acts on it. All bots are given by id.
     *
     * @param team      the speaker's team, or null
     * @param named     the bots it names, or its group call means
     * @param engaged   the bots it is for: those named, else the first
     * @param addressed the bots that owe it an answer (plain chat must name them)
     * @param call      what it calls on the speaker's side to do, or null; the engaged bots take it
     * @param stopped   the bots it stops
     */
    public record Heard(Speaker who, String text, String channel, String team, List<String> named, List<String> engaged,
            List<String> addressed, TeamWord call, List<String> stopped) {}

    private final World world;
    private final ChatModel model;
    private final LongSupplier clock;
    private final String launch;
    private final Map<String, Talker> talkers = new LinkedHashMap<>();
    private ChatSetup setup = new ChatSetup(List.of(), "", false, java.util.Set.of(), null, null);
    private long calls;

    /** @param clock milliseconds that only go forward */
    public ChatDesk(World world, ChatModel model, LongSupplier clock) {
        this.world = world;
        this.model = model;
        this.clock = clock;
        launch = "chat-" + Long.toString(clock.getAsLong(), 36) + "-";
    }

    /** Takes the host's whole setup. A bot that stays keeps its conversations. */
    public void setup(JsonObject from) { setup(ChatSetup.parse(from)); }

    public void setup(ChatSetup next) {
        var before = new LinkedHashMap<>(talkers);
        talkers.clear();
        setup = next;
        for (var bot : next.bots()) {
            var old = before.get(bot.id());
            if (old != null && old.name().equals(bot.name())) {
                old.become(bot);
                talkers.put(bot.id(), before.remove(bot.id()));
            } else {
                talkers.put(bot.id(), new Talker(this, bot));
            }
        }
        before.values().forEach(Talker::close);
    }

    public boolean commands(Speaker who) {
        return setup.anyone() || commander(who.uuid()) || commander(who.name());
    }

    private boolean commander(String who) {
        return who != null && setup.commanders().contains(who.toLowerCase(Locale.ROOT));
    }

    /** Works out what a line means; changes nothing. */
    public Heard route(Speaker who, String text) {
        var all = talkers.values();
        String team = who.name() == null ? null : world.teamOf(who.name());
        boolean ask = who.source().equals("command");
        var mentioned = ids(all.stream().filter(t -> ChatWords.names(text, t.name())));
        boolean group = mentioned.isEmpty() && all.size() > 1 && ChatWords.isGroup(text);
        // A teamed speaker's "team" or "everyone" is their own side; with no bot on it, nobody is meant.
        var named = group ? ids(all.stream().filter(t -> team == null || team.equals(world.teamOf(t.name())))) : mentioned;
        var stops = ids(all.stream().filter(t -> ChatWords.isStop(text, t.name())));
        // "focus MCBot4" names a bot of the other side: that is whom the call is about, not whom it is to.
        boolean toOne = all.stream().anyMatch(t -> mentioned.contains(t.id()) && !against(team, world.teamOf(t.name())));
        var side = !toOne && stops.isEmpty() ? side(team) : List.<String>of();
        var call = side.isEmpty() ? null : TeamWord.of(text, world.foes(who.name()));
        String channel = ask ? "ask" : "public";
        if (call != null) return new Heard(who, text, channel, team, named, side, List.of(), call, List.of());
        List<String> engaged = !named.isEmpty() || group || all.isEmpty() ? named : List.of(all.iterator().next().id());
        // What is said to the whole side is answered by one of it.
        var addressed = ask ? engaged : group && !side.isEmpty() ? side.subList(0, 1) : mentioned;
        return new Heard(who, text, channel, team, named, engaged, addressed, null, commands(who) ? stops : List.of());
    }

    private static boolean against(String team, String other) { return team != null && other != null && !team.equals(other); }

    /** The bots that take a call to {@code team}: none of a team whose bots play each for itself. */
    private List<String> side(String team) {
        if (team == null) return List.of();
        return ids(talkers.values().stream().filter(t -> t.answers() && team.equals(world.teamOf(t.name()))
                && !Boolean.TRUE.equals(world.team(t.name()).get("solo"))));
    }

    private static List<String> ids(java.util.stream.Stream<Talker> talkers) { return talkers.map(Talker::id).toList(); }

    /** Acts on a routed line: stops at once, answers on later ticks. */
    public void hear(Heard heard) {
        var who = heard.who();
        if (heard.team() != null) world.teamNote(heard.team(), who.label(), heard.text(), heard.channel());
        Talker.Question before = null;
        boolean said = false;
        for (var talker : List.copyOf(talkers.values())) {
            boolean called = heard.call() != null && heard.engaged().contains(talker.id());
            talker.observe(who.label(), heard.text(), called ? Channel.TEAM : Channel.PUBLIC);
            if (called) {
                said |= talker.call(who, heard.text(), heard.call(), !said);
            } else if (heard.stopped().contains(talker.id())) {
                talker.stop(who, heard.text(), heard.engaged().contains(talker.id()));
            } else if (talker.answers() && heard.addressed().contains(talker.id())) {
                if (ChatWords.isStop(heard.text(), talker.name())) talker.speak(REFUSED);
                else before = talker.ask(who, heard.text(), before);
            }
        }
    }

    /** A bot said something in the game: to everybody, or whispered {@code to} one. The others remember it. */
    public void said(String speaker, String text, String to) {
        for (var talker : talkers.values()) {
            if (to == null) talker.observe(speaker, text, Channel.PUBLIC);
            else if (!talker.name().equalsIgnoreCase(speaker) && (to.equalsIgnoreCase(talker.name()) || to.equalsIgnoreCase(talker.id())))
                talker.observe(speaker, text, Channel.WHISPER);
        }
    }

    /** Somebody spoke to their team alone. */
    public void teamSaid(String team, String speaker, String text) {
        for (var talker : talkers.values())
            if (team.equals(world.teamOf(talker.name()))) talker.observe(speaker, text, Channel.TEAM);
    }

    /** The host's answer to a {@code chat_tool}; false when nobody waits for it any more. */
    public boolean toolDone(String callId, JsonObject result) {
        for (var talker : talkers.values()) if (talker.toolDone(callId, result)) return true;
        return false;
    }

    /** A job of a bot ended or got further: worth a line when a player gave it in chat. */
    public void news(String bot, String type, JsonObject job) {
        var talker = talkers.get(bot);
        if (talker != null) talker.news(type, job);
    }

    public void tick() {
        for (var talker : List.copyOf(talkers.values())) talker.tick();
    }

    /** Gives up every answer under way. */
    public void close() {
        talkers.values().forEach(Talker::close);
        talkers.clear();
    }

    enum Channel {
        PUBLIC(""), WHISPER(" (whisper)"), TEAM(" (team)");

        final String mark;
        Channel(String mark) { this.mark = mark; }
    }

    // What a talker needs of the desk.
    World world() { return world; }
    ChatModel model() { return model; }
    ChatSetup setup() { return setup; }
    long now() { return clock.getAsLong(); }
    String nextCall() { return launch + ++calls; }

    /** "MCBot2 (gather), ...": every bot but this one. */
    String others(Talker self) {
        var out = new ArrayList<String>();
        for (var talker : talkers.values()) {
            if (talker == self) continue;
            String job = world.job(talker.name());
            out.add(talker.name() + " (" + (job == null ? "idle" : job) + ")");
        }
        return String.join(", ", out);
    }
}
