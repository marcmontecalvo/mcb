package com.vulpine.mcb.core.chat;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A line that is nothing but one of the orders or questions said all day: "come here", "follow me", "what are you doing?". It is
 * carried out in code, in the tick it is said, so it cannot be misread and works with no model to ask. A line that says anything
 * more is the model's.
 *
 * @param asks it only asks: anybody may, and what the bot was told before still stands
 */
record PlainOrder(String intent, JsonObject args, String done, boolean asks) {
    /** What a phrase stands for; a value of {@link #ME} is whoever says it. */
    private record Phrase(String intent, String key, Object value, String done) {}

    private static final Object ME = new Object();
    /** Answers that are read from the status. */
    private static final String EXPLAIN = "explain", CARRIED = "carried";
    private static final Phrase COME = new Phrase("goto", "player", ME, "On my way."), FOLLOW = new Phrase("follow", "player", ME, "Right behind you."),
            STAY = new Phrase("guard", "here", true, "I'll stay here."), GUARD = new Phrase("guard", "player", ME, "I'll guard you."),
            HOME = new Phrase("goto", "place", "home", "Heading home."), BASE = new Phrase("goto", "place", "base", "Heading to the base."),
            RESUME = new Phrase("resume", null, null, "Carrying on."), STORE = new Phrase("store", null, null, "I'll put my things away."),
            WHY = new Phrase("status", null, null, EXPLAIN), BAG = new Phrase("status", null, null, CARRIED);

    private static final Map<Phrase, List<String>> SAID = Map.of(
            COME, List.of("come", "come here", "come over", "come over here", "come to me", "come back", "come back here", "come back to me", "over here", "get over here", "get here"),
            FOLLOW, List.of("follow", "follow me", "keep following me", "come with me", "come along", "stay with me", "stick with me"),
            STAY, List.of("stay", "stay here", "stay there", "stay put", "stay where you are", "wait here", "wait there", "hold here", "don't move"),
            GUARD, List.of("guard me", "protect me", "defend me", "watch my back"),
            HOME, List.of("go home", "go back home", "head home"),
            BASE, List.of("go to base", "go to the base", "go back to base", "go back to the base"),
            RESUME, List.of("resume", "continue", "carry on", "go on", "keep going", "back to work", "go back to work"),
            STORE, List.of("put your stuff away", "put your things away", "put everything away", "store your stuff", "store your things", "empty your inventory", "empty your pockets"),
            WHY, List.of("status", "what are you doing", "what are you up to", "what's wrong", "whats wrong", "what is wrong", "are you stuck", "why are you stuck", "why are you stalled",
                    "why did you stop", "why are you not moving", "why aren't you moving", "why are you standing there", "why are you just standing there"),
            BAG, List.of("inventory", "what do you have", "what have you got", "what are you carrying", "what's in your inventory", "whats in your inventory"));
    private static final Map<String, Phrase> PHRASES = SAID.entrySet().stream()
            .flatMap(row -> row.getValue().stream().map(line -> Map.entry(line, row.getKey()))).collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    private static final Pattern POLITE = Pattern.compile("\\b(?:please|pls|hey|hi|ok|okay|now|just|(?:can|could|will|would) you)\\b");

    /** What {@code speaker} means by a line to this bot; null when it is not one of these. */
    static PlainOrder of(String line, String bot, String speaker) {
        if (speaker == null) return null;
        String words = ChatWords.unaddressed(line, bot).toLowerCase(Locale.ROOT).replace('\u2019', '\'').replaceAll("[^a-z' ]", " ");
        var phrase = PHRASES.get(ChatWords.flat(POLITE.matcher(words).replaceAll(" ")));
        if (phrase == null) return null;
        var args = new JsonObject();
        if (phrase.value == ME) args.addProperty(phrase.key, speaker);
        else if (phrase.value instanceof Boolean yes) args.addProperty(phrase.key, yes);
        else if (phrase.value instanceof String text) args.addProperty(phrase.key, text);
        return new PlainOrder(phrase.intent, args, phrase.done, phrase.intent.equals("status"));
    }

    /** What to say to the answer it got: {@code {ok, result}} or {@code {ok, error}}. */
    String reply(JsonObject answer) {
        if (!(answer.get("ok") != null && answer.get("ok").getAsBoolean())) return "I can't: " + answer.get("error").getAsString().replaceFirst("\\.$", "") + ".";
        if (!asks) return done;
        var status = answer.get("result") instanceof JsonObject known ? known : new JsonObject();
        if (done.equals(EXPLAIN)) return status.has("explanation") ? status.get("explanation").getAsString() : "I don't know.";
        var held = status.get("inventory") instanceof JsonObject items ? items : new JsonObject();
        return held.isEmpty() ? "I have nothing." : "I have " + held.entrySet().stream()
                .map(row -> row.getValue().getAsInt() + " " + row.getKey().replaceFirst("^minecraft:", "").replace('_', ' ')).collect(Collectors.joining(", ")) + ".";
    }
}
