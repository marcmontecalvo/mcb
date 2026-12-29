package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.vulpine.mcb.core.combat.Profiles;
import java.util.List;
import java.util.Set;

public final class FightLogicTest {
    private static void check(boolean yes, String label) { if (!yes) throw new AssertionError(label); }

    /** The one never-engage set, as the order carries it: Profiles owns it, the op only reads it. */
    private static final Set<String> NEVER = Profiles.neverEngagedTypes();

    /** A request body as the order sends it: the never-engage set present unless the case names its own. */
    private static JsonObject request(String json) {
        var body = JsonParser.parseString(json).getAsJsonObject();
        if (!body.has("never_engage")) body.add("never_engage", OpRequest.neverEngage());
        return body;
    }

    private static void rejects(String json) {
        try { FightLogic.parse(request(json)); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), json); return; }
        throw new AssertionError("accepted " + json);
    }

    private static FightLogic.Mob mob(String id, String type, double distance, double dy, boolean los) {
        return new FightLogic.Mob(id, type, distance, dy, los);
    }

    public static void main(String[] args) {
        pastItsVexes();
        // its own splash names itself apart from a witch's (live run 20261124T040230Z could not tell them)
        check(FightLogic.hurtKey("minecraft:splash_potion", true).equals("self:minecraft:splash_potion"), "own");
        check(FightLogic.hurtKey("minecraft:splash_potion", false).equals("minecraft:splash_potion"), "foe's");
        check(FightLogic.hurtKey(null, true) == null, "no source");
        var d = FightLogic.parse(request("{}"));
        check(d.radius() == 12 && d.floor() == 6 && d.maxTicks() == 600 && d.leash() == 6, "defaults");
        check(d.entity() == null && d.anchor() == null && d.weapon() == null, "optionals absent");
        check(d.neverEngage().equals(NEVER), "the op reads the set the order carried");
        var full = FightLogic.parse(request(
                "{\"entity\":\"123e4567-e89b-12d3-a456-426614174000\",\"radius\":2,\"floor\":0,\"max_ticks\":2400,"
                + "\"anchor\":[1,64.5,-3],\"leash\":32,\"weapon\":\"minecraft:iron_sword\"}"));
        check(full.radius() == 2 && full.floor() == 0 && full.maxTicks() == 2400 && full.leash() == 32, "bounds accepted");
        check(full.anchor()[1] == 64.5 && full.weapon().equals("minecraft:iron_sword"), "anchor and weapon");
        rejects("{\"radius\":1}"); rejects("{\"radius\":65}"); rejects("{\"radius\":5.5}"); rejects("{\"radius\":\"9\"}");
        rejects("{\"floor\":-1}"); rejects("{\"floor\":20}"); rejects("{\"max_ticks\":19}"); rejects("{\"max_ticks\":2401}");
        rejects("{\"leash\":0}"); rejects("{\"leash\":33}"); rejects("{\"anchor\":[1,2]}"); rejects("{\"anchor\":[1,2,\"x\"]}");
        rejects("{\"anchor\":5}"); rejects("{\"entity\":\"nope\"}"); rejects("{\"entity\":7}"); rejects("{\"weapon\":\"\"}");
        // no second copy to fall back on: a request that does not name what to never engage is refused, loudly
        try { FightLogic.parse(JsonParser.parseString("{}").getAsJsonObject()); throw new AssertionError("accepted no set"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), "never_engage is required"); }
        rejects("{\"never_engage\":\"warden\"}"); rejects("{\"never_engage\":[7]}"); rejects("{\"never_engage\":[\"\"]}");
        rejects("{\"never_engage\":[null]}");
        check(FightLogic.parse(request("{\"never_engage\":[]}")).neverEngage().isEmpty(), "an empty set is a set");
        check(FightLogic.parse(request("{\"never_engage\":[\"minecraft:zombie\"]}")).neverEngage().equals(Set.of("minecraft:zombie")),
                "whatever the order carries, not a list of its own");

        check(!FightLogic.allowPlayer(JsonParser.parseString("{}").getAsJsonObject()), "a player is no target by default");
        check(FightLogic.allowPlayer(JsonParser.parseString("{\"allow_player\":true}").getAsJsonObject()), "commanded");
        check(!FightLogic.allowPlayer(JsonParser.parseString("{\"allow_player\":false}").getAsJsonObject()), "explicitly not");
        try { FightLogic.allowPlayer(JsonParser.parseString("{\"allow_player\":\"yes\"}").getAsJsonObject()); throw new AssertionError("accepted a string"); }
        catch (BodyActions.Fail fail) { check(fail.getMessage().equals("bad_request"), "allow_player must be a boolean"); }

        check(FightLogic.endReason(6, 6, 1, 600).equals("low_health"), "health at floor ends");
        check(FightLogic.endReason(6.5, 6, 1, 600) == null, "health above floor carries on");
        check(FightLogic.endReason(20, 6, 601, 600).equals("timeout"), "timeout");
        check(FightLogic.endReason(20, 6, 600, 600) == null, "last tick still runs");
        check(FightLogic.endReason(1, 6, 601, 600).equals("low_health"), "health outranks timeout");
        // a launch in the air is not cut off by the clock: the flight finishes its dive first
        check(FightLogic.endReason(20, 6, 601, 600, true) == null, "the clock waits for a flight");
        check(FightLogic.endReason(20, 6, 601, 600, false).equals("timeout"), "no flight, the clock ends it");
        check(FightLogic.endReason(1, 6, 601, 600, true).equals("low_health"), "health still ends a flight");

        check(FightLogic.avoid(List.of(mob("a", "minecraft:creeper", 3.5, 0, true)), false, NEVER), "creeper at 3.5");
        check(FightLogic.avoid(List.of(mob("a", "minecraft:warden", 2, 0, false)), false, NEVER), "warden without line of sight");
        check(!FightLogic.avoid(List.of(mob("a", "minecraft:creeper", 3.6, 0, true)), false, NEVER), "creeper beyond 3.5");
        check(!FightLogic.avoid(List.of(mob("a", "minecraft:zombie", 1, 0, true)), false, NEVER), "zombie is not avoided");
        // hit-and-back is the creeper technique: the creeper is its target, a warden still ends it
        check(!FightLogic.avoid(List.of(mob("a", "minecraft:creeper", 2, 0, true)), true, NEVER), "creeper fought hit-and-back");
        check(FightLogic.avoid(List.of(mob("a", "minecraft:warden", 2, 0, true)), true, NEVER), "warden ends hit-and-back");
        check(FightLogic.avoid(List.of(mob("a", "minecraft:creeper", 2, 0, true)), false, NEVER), "creeper ends other styles");

        check(FightLogic.fightable("minecraft:zombie", NEVER) && !FightLogic.fightable("minecraft:creeper", NEVER)
                && !FightLogic.fightable("minecraft:warden", NEVER) && !FightLogic.fightable("minecraft:cow", NEVER), "fightable set");
        // every never-engaged type ends the fight when it closes in (the guard then escapes), as a warden always did
        for (var boss : NEVER) {
            check(FightLogic.avoid(List.of(mob("a", boss, 2, 0, true)), false, NEVER), boss + " ends the fight");
            check(FightLogic.avoid(List.of(mob("a", boss, 2, 0, true)), true, NEVER), boss + " ends hit-and-back");
            check(!FightLogic.avoid(List.of(mob("a", boss, 3.6, 0, true)), false, NEVER), boss + " beyond 3.5");
            check(!FightLogic.fightable(boss, NEVER), boss + " is never fightable");
        }
        // the creeper is not in the set: avoided at distance, fought by hit-and-back, never fought unasked
        check(!NEVER.contains(FightLogic.CREEPER) && !FightLogic.fightable(FightLogic.CREEPER, NEVER), "creeper is its own case");
        // the set is the order's: with none, only the creeper stays out of the nearest-fightable pick
        check(FightLogic.fightable("minecraft:guardian", Set.of()) && !FightLogic.fightable(FightLogic.CREEPER, Set.of()), "no set, no list");
        // a guardian (or elder guardian, ender dragon, wither) is never the next target once the current one dies
        for (var boss : NEVER) {
            var left = List.of(mob("boss", boss, 5, 0, true), mob("done", "minecraft:zombie", 9, 0, true));
            check(FightLogic.pick("gone", left, 12, NEVER).uuid().equals("done"), boss + " passed over for the zombie");
            var alone = List.of(mob("boss", boss, 5, 0, true));
            check(FightLogic.pick(null, alone, 12, NEVER) == null, boss + " alone: the fight is done, not engaged");
            check(FightLogic.pick("gone", alone, 12, NEVER) == null, boss + " after its target died: done");
        }
        var mobs = List.of(mob("far", "minecraft:zombie", 9, 0, true), mob("near", "minecraft:skeleton", 4, 1, true),
                mob("hidden", "minecraft:spider", 2, 0, false), mob("high", "minecraft:zombie", 3, 7, true),
                mob("creeper", "minecraft:creeper", 3, 0, true), mob("cow", "minecraft:cow", 1, 0, true));
        check(FightLogic.pick(null, mobs, 12, NEVER).uuid().equals("near"), "nearest fightable in view");
        check(FightLogic.pick(null, mobs, 3, NEVER) == null, "none within radius, in view, level");
        check(FightLogic.pick("far", mobs, 12, NEVER).uuid().equals("far"), "requested first");
        check(FightLogic.pick("far", mobs, 8, NEVER).uuid().equals("near"), "requested out of radius falls back");
        check(FightLogic.pick("gone", mobs, 12, NEVER).uuid().equals("near"), "requested absent falls back");
        check(FightLogic.pick("cow", mobs, 12, NEVER).uuid().equals("cow"), "requested need not be on the hostile list");
        check(FightLogic.pick(null, List.of(), 12, NEVER) == null, "empty is clear");
        // a mob pressing in on the body comes before a requested one at range: rung 2 of the arena raid sniped a
        // pillager at 15 while a vindicator's axe, 8.6 a hit through iron, cut the bot down
        var press = List.of(mob("pillager", "minecraft:pillager", 15, 0, true),
                mob("vindicator", "minecraft:vindicator", 2.2, 0, true));
        check(FightLogic.pick("pillager", press, 24, NEVER).uuid().equals("vindicator"), "the axe in its face first");
        var close = List.of(mob("pillager", "minecraft:pillager", 5, 0, true),
                mob("vindicator", "minecraft:vindicator", 2.2, 0, true));
        check(FightLogic.pick("pillager", close, 24, NEVER).uuid().equals("vindicator"), "the axe before a bow five blocks off");
        var both = List.of(mob("pillager", "minecraft:pillager", 2.8, 0, true),
                mob("vindicator", "minecraft:vindicator", 2.2, 0, true));
        check(FightLogic.pick("pillager", both, 24, NEVER).uuid().equals("pillager"), "a requested target in reach too is kept");
        var archers = List.of(mob("pillager", "minecraft:pillager", 5, 0, true),
                mob("skeleton", "minecraft:skeleton", 2.2, 0, true));
        check(FightLogic.pick("pillager", archers, 24, NEVER).uuid().equals("pillager"), "an archer beside it does not press");
        var vexed = List.of(mob("evoker", "minecraft:evoker", 5, 0, true), mob("vex", "minecraft:vex", 2.2, 0, true));
        check(FightLogic.pick("evoker", vexed, 24, NEVER).uuid().equals("evoker"), "the evoker before its vexes");
        var walled = List.of(mob("pillager", "minecraft:pillager", 15, 0, true),
                mob("vindicator", "minecraft:vindicator", 2.2, 0, false));
        check(FightLogic.pick("pillager", walled, 24, NEVER).uuid().equals("pillager"), "one it cannot see does not press");
        var creeper = List.of(mob("pillager", "minecraft:pillager", 15, 0, true),
                mob("creeper", "minecraft:creeper", 2.2, 0, true));
        check(FightLogic.pick("pillager", creeper, 24, NEVER).uuid().equals("pillager"), "a creeper is never fought for it");

        // Live trial 20261223T000256Z: a vindicator walked up on a bow drawn at an evoker and landed every hit
        var caster = mob("e", "minecraft:evoker", 9.0, 0, true);
        java.util.function.Function<FightLogic.Mob, Set<String>> closes = m -> FightLogic.pressing("e", List.of(caster, m), NEVER);
        check(closes.apply(mob("v", "minecraft:vindicator", 5.0, 0, true)).equals(Set.of("v")), "an axe about to land presses");
        check(closes.apply(mob("v", "minecraft:vindicator", 5.8, 0, true)).isEmpty(), "the planner must already count it as pressing");
        check(closes.apply(mob("z", "minecraft:zombie", 4.0, 0, true)).isEmpty(), "a zombie four blocks off can wait");
        check(closes.apply(mob("z", "minecraft:zombie", 2.4, 0, true)).equals(Set.of("z")), "a zombie in reach presses");
        check(closes.apply(mob("x", "minecraft:vex", 1.5, 0, true)).isEmpty(), "vexes end with the evoker");
        check(closes.apply(mob("v", "minecraft:vindicator", 5.0, 0, false)).isEmpty(), "one behind a wall does not press");
        check(closes.apply(mob("v", "minecraft:vindicator", 5.0, 7, true)).isEmpty(), "nor one on another level");
        check(closes.apply(mob("c", "minecraft:creeper", 2.0, 0, true)).isEmpty(), "a creeper is backed away from, not met");
        check(FightLogic.pressing("e", List.of(mob("e", "minecraft:evoker", 2.8, 0, true), mob("v", "minecraft:vindicator", 2.0, 0, true)), NEVER).isEmpty(),
                "a target in reach keeps the fight");
        check(FightLogic.pressing("v", List.of(mob("v", "minecraft:vindicator", 4.0, 0, true), mob("w", "minecraft:vindicator", 5.0, 0, true)), NEVER).isEmpty(),
                "a farther axe does not take the fight from a nearer one");
        check(FightLogic.pressing("gone", List.of(mob("v", "minecraft:vindicator", 4.0, 0, true)), NEVER).isEmpty(), "no target, nothing to leave");

        // Live trial 20261223T081935Z: the vindicator dead, the body chased the evoker and its vexes with the axe it had
        // drawn, landed next to nothing and was worn down. The planner takes the bow to an evoker, so it is asked again.
        var after = List.of(caster, mob("x", "minecraft:vex", 2.0, 0, true));
        check(FightLogic.casterLeft(after, 24, NEVER), "an evoker out of reach is the planner's to answer");
        check(!FightLogic.casterLeft(List.of(mob("x", "minecraft:vex", 2.0, 0, true), mob("z", "minecraft:zombie", 6, 0, true)), 24, NEVER), "no caster: on to the next foe");
        check(!FightLogic.casterLeft(List.of(mob("e", "minecraft:evoker", 2.5, 0, true)), 24, NEVER), "one in reach is struck where it stands");
        check(!FightLogic.casterLeft(List.of(caster, mob("w", "minecraft:vindicator", 4, 0, true)), 24, NEVER), "a second axe on the body comes first");
        check(!FightLogic.casterLeft(List.of(mob("e", "minecraft:evoker", 9, 0, false)), 24, NEVER), "nor one out of sight");
        check(!FightLogic.casterLeft(after, 8, NEVER), "nor past the fight's radius");

        // Live trial 20261221T131042Z: a creeper hit on ice slid 13 blocks off while the body backed away from it, the fight
        // ended "clear" and the guard stood down beside a hurt creeper in plain view. A player goes back and finishes it.
        var knocked = List.of(mob("hurt", "minecraft:creeper", 13.5, 0, true), mob("other", "minecraft:zombie", 13, 0, true));
        check(FightLogic.pick("hurt", knocked, 12, NEVER) == null, "past the fight's radius");
        check(FightLogic.unfinished("hurt", knocked, NEVER).uuid().equals("hurt"), "the foe it has hit is still its own");
        check(FightLogic.unfinished(null, knocked, NEVER) == null, "one it never hit is not looked for out there");
        check(FightLogic.unfinished("gone", knocked, NEVER) == null, "nor one that died");
        check(FightLogic.unfinished("hurt", List.of(mob("hurt", "minecraft:creeper", FightLogic.UNFINISHED + .1, 0, true)), NEVER) == null, "past the range a mob follows from it is let go");
        check(FightLogic.unfinished("hurt", List.of(mob("hurt", "minecraft:creeper", 13, 0, false)), NEVER) == null, "and out of sight");
        check(FightLogic.unfinished("hurt", List.of(mob("hurt", "minecraft:creeper", 13, -FightLogic.MAX_DY - 1, true)), NEVER) == null, "and one knocked down a drop");
        check(FightLogic.unfinished("hurt", knocked, java.util.Set.of("minecraft:creeper")) == null, "and one it may not engage");

        // a stand-off band past the radius widens it: a bow never backs out of its own fight
        check(FightLogic.reach(12, 0) == 12, "no band: the radius");
        check(FightLogic.reach(12, 15) == 15 + FightLogic.KEEP_MARGIN, "band max plus a margin");
        check(FightLogic.reach(24, 15) == 24, "a wider radius stands");
        check(FightLogic.reach(12, 30.5) == FightLogic.MAX_REACH, "capped at the box the op may scan");

        // the dragon circles its island 60 blocks off: the order reaches it, and nothing else is picked out there
        check(FightLogic.parse(request("{\"radius\":62}")).radius() == 62, "a boss is fought past the scan box");
        check(FightLogic.reach(62, 15) == 62, "a boss order's own radius stands");
        var dragon = List.of(mob("dragon", "minecraft:ender_dragon", 60, 50, true), mob("other", "minecraft:zombie", 40, 0, true));
        check(FightLogic.pick("dragon", dragon, 62, NEVER).uuid().equals("dragon"), "the dragon asked for, high and far");
        check(FightLogic.pick("gone", dragon, 62, NEVER) == null, "no other mob is fought past the scan box");

        // a chase path round a ledge the straight step cannot climb (live trial: an axe stood under a
        // skeleton two blocks up for 200 ticks)
        java.util.function.IntBinaryOperator ledge = (x, z) -> x >= 1 && x <= 6 ? (x == 1 && z == 4 ? 67 : 68) : 66;
        FightLogic.Steps walk = (x, y, z, dx, dz) -> {
            int ny = ledge.applyAsInt(x + dx, z + dz);
            return ny - y <= 1 && y - ny <= FightLogic.MAX_DROP ? Double.valueOf(ny) : null;
        };
        var path = FightLogic.chase(new double[] {0, 66, 0}, 4.5, 68, 0.5, 2.5, walk, 4096);
        check(path != null && !path.isEmpty(), "a way round by the ramp");
        check(path.get(0)[0] == 0 && path.get(0)[2] == 1, "first step along the ledge toward the ramp");
        var last = path.get(path.size() - 1);
        check(Math.hypot(last[0] + .5 - 4.5, last[2] + .5 - 0.5) <= 2.5 && Math.abs(last[1] - 68) <= 1.5,
                "ends in reach of the target");
        for (int i = 1; i < path.size(); i++)
            check(Math.abs(path.get(i)[0] - path.get(i - 1)[0]) + Math.abs(path.get(i)[2] - path.get(i - 1)[2]) == 1,
                    "one cardinal step at a time");
        java.util.function.IntBinaryOperator cliff = (x, z) -> x >= 1 ? 68 : 66;
        FightLogic.Steps blocked = (x, y, z, dx, dz) -> {
            int ny = cliff.applyAsInt(x + dx, z + dz);
            return ny - y <= 1 && y - ny <= FightLogic.MAX_DROP ? Double.valueOf(ny) : null;
        };
        double[] foot = {0, 66, 0};
        check(FightLogic.chase(foot, 4.5, 68, 0.5, 2.5, blocked, 4096) == null, "a cliff: no way up");
        check(FightLogic.chase(foot, 1.5, 66, 0.5, 2.5, walk, 4096).isEmpty(), "in reach: no steps");
        check(FightLogic.chase(foot, 4.5, 68, 0.5, 2.5, walk, 3) == null, "a node cap gives up");
        FightLogic.Steps flat = (x, y, z, dx, dz) -> 66.0;
        check(FightLogic.chase(foot, 40.5, 66, 0.5, 2.5, flat, 100000) == null, "never past CHASE_SPAN from the start");
        FightLogic.Steps slab = (x, y, z, dx, dz) -> x + dx == 1 ? 66.5 : x + dx >= 2 ? 67.0 : 66.0;
        var up = FightLogic.chase(foot, 4.5, 67, 0.5, 1.0, slab, 4096);
        check(up != null && up.get(0)[1] == 66.5, "a slab is a half-block stance on the way");

        // the straight way open again: the walk round is done with (live: an axe stood in a vindicator's reach through
        // its cooldown because a walk round a step it had long passed still held the crit forecast off)
        check(FightLogic.open(foot, 4.5, 66, 2.5, 6, flat), "flat: open");
        check(FightLogic.open(foot, .5, 66, .5, 6, blocked), "in its own cell: open");
        check(!FightLogic.open(foot, 4.5, 68, .5, 6, walk), "a ledge two up in between: not open");
        check(FightLogic.open(foot, 4.5, 67, .5, 6, slab), "a slab and a step: open");
        check(!FightLogic.open(foot, 9.5, 66, .5, 6, flat), "farther than asked: not open");

        // The loud cap: a launch whose miss would leave the body under the health floor is never taken (it is said in the result).
        // The game takes back a wind charge's own rise: only the drop below the launch counts.
        check(FightLogic.missDrop(64, 64) == 0 && FightLogic.missDrop(64, 66) == 0, "a target level with the launch or above it");
        check(FightLogic.missDrop(64, 59) == 5, "a target below it");
        var healthy = com.vulpine.mcb.body.FallDamage.Body.HEALTHY;
        check(!FightLogic.unsurvivable(4, healthy) && !FightLogic.unsurvivable(8, healthy), "a healthy body takes a launch's fall");
        check(FightLogic.unsurvivable(8, healthy.withHealth(9)), "a hurt body does not");
        check(!FightLogic.unsurvivable(3, healthy.withHealth(7)), "a harmless drop never ends a fight");
        check("unsurvivable_drop".equals(FightLogic.UNSURVIVABLE), "the reason");
        // damage dealt to the target between two ticks: a drop in health, never a heal, never below zero
        check(FightLogic.dealt(20, 14) == 6, "a hit");
        check(FightLogic.dealt(5, -2) == 5, "a kill counts the health it had");
        check(FightLogic.dealt(10, 12) == 0, "a heal is not negative damage");

        check(FightLogic.direction(3, 1)[0] == 1 && FightLogic.direction(3, 1)[1] == 0, "east");
        check(FightLogic.direction(-3, 1)[0] == -1, "west");
        check(FightLogic.direction(1, 3)[1] == 1 && FightLogic.direction(1, -3)[1] == -1, "south and north");
        climbs();
        check(FightLogic.withinLeash(null, 1, 100, 100, 100), "no anchor, no leash");
        double[] anchor = {0.5, 64, 0.5};
        check(FightLogic.withinLeash(anchor, 6, 6, 64, 0), "on the leash edge");
        check(!FightLogic.withinLeash(anchor, 6, 7, 64, 0), "past the leash");
        check(!FightLogic.withinLeash(anchor, 6, 0, 71, 0), "leash counts height");

        frozenPond();
        aloft();
        facing();

        // No path to the target: wait while it comes closer, give up on one that does not
        // (live trial 20261123T193934Z: a zombie walking up was given up on within a second).
        check(FightLogic.noPath(100, 7.0, 100 + FightLogic.CHASE_GIVE_UP - 1, 7.0) == null, "still waiting");
        check("unreachable".equals(FightLogic.noPath(100, 7.0, 100 + FightLogic.CHASE_GIVE_UP, 7.0)), "it never came");
        check("unreachable".equals(FightLogic.noPath(100, 7.0, 100 + FightLogic.CHASE_GIVE_UP, 6.5)), "a half step is not coming");
        check("closing".equals(FightLogic.noPath(100, 7.0, 120, 7.0 - FightLogic.CLOSING)), "a block nearer: it is coming");
        check("closing".equals(FightLogic.noPath(100, 7.0, 100 + FightLogic.CHASE_GIVE_UP * 3, 3.0)), "closing outranks the wait");
        // a search reports how far it got, for the failure's evidence
        var boxed = FightLogic.search(new double[] {0, 66, 0}, 4.5, 68, 0.5, 2.5, (x, y, z, dx, dz) -> null, 4096);
        check(boxed.path() == null && boxed.expanded() == 1, "no way out of the start");
        var open = FightLogic.search(foot, 4.5, 68, 0.5, 2.5, walk, 4096);
        check(open.path() != null && open.expanded() > 1, "a path and its search size");

        // Kills: a target that died with the body as its killer counts once, however it died (live trial
        // 20261123T201313Z: three arrows took a zombie's 20 health and the fight reported no kill). The death
        // itself is the count (AFTER_DEATH, routed to the killer's body): a Carpet player is back at 20 health
        // when die() returns, so a health read after the swing saw no kill (arena teams 20261220T152151Z)
        var kills = new FightLogic.Kills();
        String z = "minecraft:zombie", vex = "minecraft:vex";
        check(kills.count() == 0 && !kills.has("a"), "no death yet: no kill");
        check(kills.died("a", z) && kills.count() == 1, "our kill");
        check(!kills.died("a", z) && kills.count() == 1, "the same death heard again");
        check(kills.died("b", z) && kills.count() == 2, "a second target");
        // by type: an evoker's vexes are kills, but not the raid's evoker
        check(kills.died("v", vex), "a vex");
        check(kills.types().equals(java.util.Map.of(z, 2, vex, 1)), "kills by type " + kills.types());
        // a hunt asks whether its own animal died, not whether anything did
        check(kills.has("a") && kills.has("b") && !kills.has("c") && !kills.has(null), "which died");

        // the damage the body took, by what dealt it (a raid's deaths are read from it)
        var hurt = new FightLogic.Hurt(20f);
        String fangs = "minecraft:evoker_fangs";
        hurt.seen(14f, fangs);
        hurt.seen(15f, fangs);  // regeneration: nothing taken
        hurt.seen(11f, vex);
        hurt.seen(11f, vex);    // no change
        hurt.seen(5f, fangs);
        check(hurt.taken().equals(java.util.Map.of(fangs, 12.0, vex, 4.0)), "hurt by source " + hurt.taken());
        check(fangs.equals(hurt.last()), "the last source " + hurt.last());
        hurt.seen(-3f, null);  // a kill counts only the health it had; an unknown source has a name too
        check(hurt.taken().get("unknown") == 5.0 && "unknown".equals(hurt.last()), "unknown source, clamped");
        check(new FightLogic.Hurt(20f).last() == null, "unhurt: no last source");

        check("minecraft:stone_sword".equals(FightLogic.desiredWeapon("minecraft:stone_sword", true, "minecraft:iron_sword")), "requested weapon carried");
        check("minecraft:iron_sword".equals(FightLogic.desiredWeapon("minecraft:stone_sword", false, "minecraft:iron_sword")), "requested broke, best instead");
        check(FightLogic.desiredWeapon(null, false, null) == null, "empty hand when nothing");
        check(!FightLogic.needsReselect(null, null) && FightLogic.needsReselect(null, "a") && !FightLogic.needsReselect("a", "a"), "reselect");
        int wood = FightLogic.weaponScore(true, false, false, 59), iron = FightLogic.weaponScore(true, false, false, 250);
        int axe = FightLogic.weaponScore(false, true, false, 1561), mace = FightLogic.weaponScore(false, false, true, 500);
        check(iron > wood && wood > axe && axe > mace && mace > 0, "sword, axe, then the mace");
        check(FightLogic.weaponScore(false, false, false, 64) == 0, "anything else is no better than fists");
        System.out.println("FightLogicTest ok");
    }

    private record Key(int x, int y, int z) { }
    private static final java.util.Map<String, Object> AIR = java.util.Map.of("block", "minecraft:air",
            "collision_boxes", List.of(), "fluid", "minecraft:empty");
    /**
     * Live trial 20261221T103953Z, mace smashes: at the top of a 12-block launch the target two blocks away was out of
     * the fight's radius and its height band, so three fights of five ended "done" in mid-air with the target alive.
     * While its own launch carries the body, the fight looks from where it left the ground.
     */
    private static void aloft() {
        var aloft = FightLogic.seen("z", "minecraft:zombie", 10, 64, 0, new double[] {8, 76, 0}, 64.0, true);
        check(aloft.distance() == 2 && aloft.dy() == 0, "seen from the ground it left: " + aloft);
        check(FightLogic.pick("z", List.of(aloft), 12, NEVER) == aloft, "the requested target is kept");
        check(FightLogic.pick(null, List.of(aloft), 12, NEVER) == aloft, "and one picked by itself");
        var fallen = FightLogic.seen("z", "minecraft:zombie", 10, 64, 0, new double[] {8, 76, 0}, null, true);
        check(fallen.dy() == -12 && Math.abs(fallen.distance() - Math.hypot(2, 12)) < 1e-9, "on its own feet the height counts: " + fallen);
        check(FightLogic.pick("z", List.of(fallen), 12, NEVER) == null, "a target a dozen blocks below a ledge is let go");
        var off = FightLogic.seen("z", "minecraft:zombie", 28, 64, 0, new double[] {8, 76, 0}, 64.0, true);
        check(FightLogic.pick("z", List.of(off), 12, NEVER) == null, "one that ran off is let go, aloft or not");
    }

    private static java.util.Map<String, Object> solid(String block) {
        return java.util.Map.of("block", block, "collision_boxes", List.of(List.of(0, 0, 0, 1, 1, 1)),
                "fluid", "minecraft:empty");
    }

    /** Each chase step is swept along its own heading: a hole south of the start never blocks a step east. */
    /** A hop up a step keeps the key held until the body's middle is over it: from a standstill against the step nothing else carries it on. */
    private static void climbs() {
        var east = FightLogic.Climb.of(-308.3, 4.7, new int[] {1, 0}, 1);
        check(east.forward() == 1 && east.pushing(-308.3, 4.7), "against the step: push");
        check(east.pushing(-308.01, 5.2), "its middle is still short of it");
        check(!east.pushing(-307.95, 4.7), "over the step: let go, the next one is not looked at yet");
        var north = FightLogic.Climb.of(2.5, 8.2, new int[] {0, -1}, -1);
        check(north.forward() == -1 && north.pushing(2.5, 8.0) && north.pushing(3.4, 8.0), "backing up a step, along z");
        check(!north.pushing(2.5, 7.99), "and over it");
        // the hop itself, from a standstill with the box against the step: with the key held it gets there, with one tick of it it does not
        for (boolean held : new boolean[] {true, false}) {
            double x = -.3, v = 0;
            var climb = FightLogic.Climb.of(x, 0, new int[] {1, 0}, 1);
            double[] feet = CritForecast.feet(0);
            int t = 0;
            for (; t < feet.length && (t == 0 || feet[t] > 1 || feet[t] > feet[t - 1]); t++) {
                boolean push = t == 0 || held && climb.pushing(x, 0);
                v += push ? (t == 0 ? CritForecast.WALK : CritForecast.AIR_WALK) * CritForecast.INPUT : 0;
                if (feet[t] < 1) v = 0;  // the step's face
                x += v;
                v *= CritForecast.AIR_DRAG;
            }
            check(x > -.3 == held, (held ? "the held key" : "one tick of it") + " ends at " + x);
        }
    }

    private static void facing() {
        var cells = new java.util.HashMap<Key, java.util.Map<String, Object>>();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            boolean hole = z == 1;  // a deep trench along the start's south side
            for (int y = 55; y <= 63; y++) cells.put(new Key(x, y, z), hole || y == 63 ? AIR : solid("minecraft:stone"));
            for (int y = 64; y <= 67; y++) cells.put(new Key(x, y, z), AIR);
        }
        var steps = FightLogic.steps(new RouteGeometry((x, y, z) -> cells.get(new Key(x, y, z))), 20, null, 0);
        check(steps.next(0, 63, 0, 1, 0) != null, "east along the trench edge");
        check(steps.next(0, 63, 0, -1, 0) != null, "west along the trench edge");
        check(steps.next(0, 63, 0, 0, -1) != null, "north away from it");
        check(steps.next(0, 63, 0, 0, 1) == null, "south into it is no step");
    }

    /**
     * Live trial 20261123T193934Z, sword against zombie: the bot on a frozen pond (ice at y 62 over water), the
     * zombie one block down beside it on a one-layer snow cover (no collision) over stone. The fight's chase found
     * no path three times running and ended "unreachable" within a second.
     */
    private static void frozenPond() {
        var cells = new java.util.HashMap<Key, java.util.Map<String, Object>>();
        var water = java.util.Map.<String, Object>of("block", "minecraft:water", "collision_boxes", List.of(),
                "fluid", "minecraft:water", "properties", java.util.Map.of("level", "0"));
        var snow = java.util.Map.<String, Object>of("block", "minecraft:snow", "collision_boxes", List.of(),
                "fluid", "minecraft:empty", "properties", java.util.Map.of("layers", "1"), "replaceable", true);
        for (int x = -8; x <= 8; x++) for (int z = -12; z <= 6; z++) {
            boolean bank = z <= -6;  // the zombie's side: stone, one block lower, under snow
            cells.put(new Key(x, 59, z), solid("minecraft:stone"));
            cells.put(new Key(x, 60, z), bank ? solid("minecraft:stone") : water);
            cells.put(new Key(x, 61, z), bank ? solid("minecraft:stone") : water);
            cells.put(new Key(x, 62, z), bank ? snow : solid("minecraft:ice"));
            for (int y = 63; y <= 67; y++) cells.put(new Key(x, y, z), AIR);
        }
        var geometry = new RouteGeometry((x, y, z) -> cells.get(new Key(x, y, z)));
        var steps = FightLogic.steps(geometry, 20, null, 0);
        double[] start = {0, 63, 0};
        check(FightLogic.stance(geometry, new RouteMotor.Pose(.5, 63, .5, 0, 0, 180, true, 20), 0, 63, -1, null, 0) == 63,
                "ice is a level stance facing north");
        var path = FightLogic.chase(start, 3.5, 62, -6.5, 2.5, steps, FightLogic.CHASE_NODES);
        check(path != null && !path.isEmpty(), "a path across the ice to a mob a block down");
        var last = path.get(path.size() - 1);
        check(Math.hypot(last[0] + .5 - 3.5, last[2] + .5 + 6.5) <= 2.5, "it ends in reach");
        for (int i = 0; i < path.size(); i++) {
            var from = i == 0 ? start : path.get(i - 1);
            check(Math.abs(path.get(i)[0] - from[0]) + Math.abs(path.get(i)[2] - from[2]) == 1, "one cardinal step at a time");
        }
        // west and east too: every heading is checked along its own way, not one fixed facing
        check(FightLogic.chase(start, -6.5, 62, -6.5, 2.5, steps, FightLogic.CHASE_NODES) != null, "north-west");
        check(FightLogic.chase(start, 6.5, 63, 3.5, 2.5, steps, FightLogic.CHASE_NODES) != null, "south-east on the ice");
    }

    /** Raid ladder 20261229T1829: a vex within 3 blocks took the bow off the evoker each time, 230 ticks for each evoker. */
    private static void pastItsVexes() {
        var evoker = new FightLogic.Mob("e", "minecraft:evoker", 15, 0, true);
        var vex = new FightLogic.Mob("x", "minecraft:vex", 1.5, 0, true);
        var brute = new FightLogic.Mob("v", "minecraft:vindicator", 2.5, 0, true);
        var none = java.util.Set.<String>of();
        var mobs = java.util.List.of(evoker, vex);
        check(FightLogic.pick("e", FightLogic.pastVexes("e", mobs, true), 32, none).uuid().equals("e"), "a scratch: the evoker");
        check(FightLogic.pick("e", FightLogic.pastVexes("e", mobs, false), 32, none).uuid().equals("x"), "a blow that hurts: the vex first");
        check(FightLogic.pick("e", FightLogic.pastVexes("e", java.util.List.of(evoker, vex, brute), true), 32, none).uuid().equals("v"),
                "a vindicator in the face still comes first");
        check(FightLogic.pastVexes("x", mobs, true).equals(mobs), "a vex asked for is fought");
        check(FightLogic.pastVexes(null, mobs, true).equals(mobs), "no one asked for: whoever is near");
        check(FightLogic.pastVexes("e", java.util.List.of(vex), true).size() == 1, "the evoker gone: its vexes are fought");
    }
}
