package com.vulpine.mcb.body;

import com.vulpine.mcb.core.world.Players;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** LivePlayers against a stubbed player list (a MinecraftServer cannot be built here): no server or client. */
public final class LivePlayersTest {
    private static int checks;
    private static void check(boolean yes, String label) {
        checks++; if (!yes) throw new AssertionError(label);
    }

    private static void aPlayerWhoRelogsIsFoundAgain() {
        var list = new HashMap<String, Players.Player>(); // the server's list, keyed as the game keys it
        var players = new LivePlayers(name -> Optional.ofNullable(list.get(name.toLowerCase(Locale.ROOT))), id -> Optional.empty());
        list.put("steve", new Players.Player("Steve", "overworld", 1, 64, 1, true));
        check(players.find("Steve").isPresent(), "online: found");
        list.remove("steve");
        check(players.find("Steve").isEmpty(), "logged out: not found");
        list.put("steve", new Players.Player("Steve", "overworld", 30, 64, 5, true));
        var back = players.find("Steve");
        check(back.isPresent() && back.get().x() == 30, "relogged (a new player object): found where they are now");
        list.put("steve", new Players.Player("STEVE", "nether", 2, 70, 2, false));
        var other = players.find("steve");
        check(other.isPresent() && other.get().name().equals("STEVE") && other.get().dimension().equals("nether"),
                "relogged in another case and place: found, nothing kept from before");
        Map<String, Players.Player> bodies = new HashMap<>();
        var withBody = new LivePlayers(name -> Optional.empty(), id -> Optional.ofNullable(bodies.get(id)));
        check(withBody.body("b1").isEmpty(), "no living player: no body");
        bodies.put("b1", new Players.Player("b1", "overworld", 0, 64, 0, true));
        check(withBody.body("b1").isPresent(), "a respawned body is found again");
    }

    public static void main(String[] args) {
        aPlayerWhoRelogsIsFoundAgain();
        System.out.println("LivePlayers: " + checks + " checks passed");
    }
}
