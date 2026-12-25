package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.vulpine.mcb.core.arena.lobby.LobbyMap;
import com.vulpine.mcb.core.arena.plan.Plan;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import com.vulpine.mcb.core.arena.plan.PlanValidator;
import com.vulpine.mcb.core.world.Cell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Every arena takes every team, and teams far bigger than the two to ten it was drawn for. */
class StartPadsTest {
    static List<String> names() { return Designs.NAMES; }

    @ParameterizedTest
    @MethodSource("names")
    void everyArenaTakesEveryTeamWithEightPadsOrMoreEach(String name) {
        Plan plan = Designs.build(name);
        assertEquals(PlanLimits.TEAM_NAMES, List.copyOf(plan.teams().keySet()));
        assertEquals(PlanLimits.TEAM_NAMES.size(), plan.capacity().teams());
        assertEquals(PlanLimits.MAX_PER_TEAM, plan.capacity().perTeam());
        plan.teams().forEach((team, t) -> assertTrue(t.pads().size() >= 8, name + " " + team + " has " + t.pads().size()));
        assertEquals(List.of(), PlanValidator.validate(plan));
    }

    @ParameterizedTest
    @MethodSource("names")
    void theDrawnPadsStayFirstAndNothingIsBuiltDifferently(String name) {
        Plan drawn = Designs.drawn(name, JsonParser.parseString("{}").getAsJsonObject());
        Plan plan = Designs.build(name);
        assertEquals(drawn.fills(), plan.fills());
        assertEquals(drawn.mobSpawns(), plan.mobSpawns());
        assertEquals(drawn.capacity().mobs(), plan.capacity().mobs());
        drawn.teams().forEach((team, t) -> {
            assertEquals(t.pads(), plan.teams().get(team).pads().subList(0, t.pads().size()), name + " " + team);
            assertEquals(t.entry(), plan.teams().get(team).entry(), name + " " + team);
        });
    }

    @ParameterizedTest
    @MethodSource("names")
    void theFirstFourTeamsStartApart(String name) {
        List<Plan.Team> teams = new ArrayList<>(Designs.build(name).teams().values()).subList(0, 4);
        for (int a = 0; a < 4; a++) {
            for (int b = a + 1; b < 4; b++) {
                Cell one = teams.get(a).pads().getFirst(), two = teams.get(b).pads().getFirst();
                double apart = Math.hypot(one.x() - two.x(), one.z() - two.z());
                assertTrue(apart >= 8, name + " teams " + a + " and " + b + " start " + apart + " apart");
            }
        }
    }

    @Test
    void noPadIsSharedAndAFilledPlanIsFilledTheSameAgain() {
        for (String name : Designs.NAMES) {
            Plan plan = Designs.build(name);
            List<Cell> all = new ArrayList<>();
            plan.teams().values().forEach(t -> all.addAll(t.pads()));
            assertEquals(all.size(), new HashSet<>(all).size(), name);
            assertEquals(plan, StartPads.fill(plan, plan.capacity().perTeam()), name);
        }
    }

    @Test
    void aDesignedArenaTakesEveryTeamAndTheTeamSizeItsFormAsksFor() {
        Plan plan = Designs.build("custom", JsonParser.parseString(
                "{\"name\":\"big_pit\",\"width\":60,\"depth\":40,\"per_team\":32,\"mobs\":0}").getAsJsonObject());
        assertEquals(PlanLimits.TEAM_NAMES.size(), plan.capacity().teams());
        assertEquals(32, plan.capacity().perTeam());
        assertEquals(List.of(), PlanValidator.validate(plan));
    }

    @Test
    void theSmallestDesignedArenaStillTakesFourTeamsOfEight() {
        Plan plan = Designs.build("custom", JsonParser.parseString(
                "{\"name\":\"tiny\",\"width\":20,\"depth\":16,\"per_team\":8,\"mobs\":0}").getAsJsonObject());
        assertEquals(8, plan.capacity().perTeam());
        assertTrue(plan.capacity().teams() >= 4, "teams " + plan.capacity().teams());
        assertEquals(List.of(), PlanValidator.validate(plan));
    }

    @Test
    void aMapSeatsNoMoreThanAMatchHolds() {
        var map = LobbyMap.of(Designs.build("duel"));
        assertEquals(PlanLimits.TEAM_NAMES, map.teams());
        assertEquals(PlanLimits.MAX_PER_TEAM, map.perTeam());
        assertEquals(PlanLimits.MAX_PLAYERS, map.maxPlayers());
    }
}
