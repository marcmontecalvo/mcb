package com.vulpine.mcb.core.orders;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/** What a bot tells its own side, without the other side hearing it. */
final class TeamTalk {
    private final World world;

    TeamTalk(World world) { this.world = world; }

    /**
     * Says it to the bot's team: its bots read it off the team's board and its people get a whisper. Aloud only when there is
     * no other team, or when no person plays, so that whoever watches can follow. Without a team it is plain chat.
     */
    JsonObject say(String bot, String text) {
        var teams = world.teams();
        String team = teams.entrySet().stream().filter(side -> has(side.getValue(), bot)).map(side -> side.getKey()).findFirst().orElse(null);
        var heard = new JsonArray();
        if (team == null) {
            world.speak(bot, text, null);
            world.emit("bot_said", Json.of("name", bot, "text", text, "to", null));
            heard.add("public");
            return Json.of("said", text, "team", null, "delivered_to", heard);
        }
        var bots = world.bots();
        var mates = teams.get(team).stream().filter(mate -> !mate.equalsIgnoreCase(bot)).toList();
        world.teamNote(team, bot, text);
        mates.stream().filter(mate -> has(bots, mate)).forEach(heard::add);
        world.emit("team_said", Json.of("name", bot, "team", team, "text", text, "heard", heard.deepCopy()));
        var people = mates.stream().filter(mate -> !has(bots, mate)).toList();
        boolean watched = teams.entrySet().stream().filter(side -> !side.getKey().equals(team))
                .allMatch(side -> side.getValue().stream().allMatch(foe -> has(bots, foe)));
        String tagged = "[" + team + "] " + text;
        if (teams.size() <= 1) {
            world.speak(bot, text, null);
            heard.add("public");
        } else if (!people.isEmpty()) {
            for (String person : people) {
                world.speak(bot, cut(tagged), person);
                heard.add(person);
            }
        } else if (watched) {
            world.speak(bot, cut(tagged), null);
            heard.add("public");
        }
        return Json.of("said", text, "team", team, "delivered_to", heard);
    }

    private static String cut(String line) { return line.length() <= Arguments.SAY_MAX ? line : line.substring(0, Arguments.SAY_MAX); }

    private static boolean has(List<String> names, String name) { return names.stream().anyMatch(name::equalsIgnoreCase); }
}
