package com.vulpine.mcb.core.arena.standings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The after-action table: Minecraft font widths, pixel padding, aligned columns. */
class RecapTest {
    private static int width(List<Seg> segs) {
        int px = 0;
        for (var s : segs) px += Recap.width(s.text(), s.bold());
        return px;
    }

    private static String plain(List<Seg> line) {
        var out = new StringBuilder();
        for (var s : line) out.append(s.text());
        return out.toString();
    }

    /** Where each of the five number columns ends on a row, in pixels (its last five words, the star left out). */
    private static List<Integer> ends(List<Seg> row) {
        var out = new ArrayList<Integer>();
        int x = 0;
        for (var s : row) {
            x += Recap.width(s.text(), s.bold());
            if (!s.text().isBlank() && !s.text().contains("★")) out.add(x);
        }
        return out.subList(out.size() - 5, out.size());
    }

    private static void aligned(List<List<Seg>> rows, String label) {
        var first = ends(rows.get(0));
        for (var row : rows) {
            var at = ends(row);
            for (int c = 0; c < 5; c++)
                assertTrue(Math.abs(at.get(c) - first.get(c)) <= 1, label + ": column " + c + " ends at " + at + " not " + first + " in '" + plain(row) + "'");
        }
    }

    private static Seg cell(List<Seg> row, String text) {
        return row.stream().filter(s -> s.text().equals(text)).findFirst().orElseThrow(() -> new AssertionError("no '" + text + "' in " + plain(row)));
    }

    @Test
    void widthsAreTheDefaultFontsAdvances() {
        assertEquals(28, Recap.width("MCBot", false), "M C B o 6, t 4");
        assertEquals(33, Recap.width("MCBot", true), "bold: a pixel more a character");
        assertEquals(10, Recap.width("Ill", false));
        assertEquals(7, Recap.width("if", false));
        assertEquals(4, Recap.width(" ", false));
        assertEquals(5, Recap.width(" ", true));
        assertEquals(18, Recap.width("212", false));
        assertEquals(65, Recap.width("FlamableChkn", false));
        assertEquals(14, Recap.width("@~", false));
        assertEquals(6, Recap.width("`l", false), "grave and l are 3 px");
        assertEquals(8, Recap.width("\"I", false), "quote and capital i are 4 px");
        assertEquals(10, Recap.width("(k", false), "parenthesis and k are 5 px");
        assertEquals(4, Recap.width("!,", false), "narrow punctuation is 2 px");
        assertEquals(6, Recap.width("😀", false), "a surrogate pair is one glyph");
    }

    @Test
    void paddingIsSpacesAndBoldSpaces() {
        assertTrue(Recap.pad(0).isEmpty());
        assertTrue(Recap.pad(-3).isEmpty());
        for (int px : new int[] {4, 5, 8, 9, 10, 12, 13, 14, 15, 16, 17, 23, 40, 97})
            assertEquals(px, width(Recap.pad(px)), "exactly " + px);
        assertEquals(1, Math.abs(width(Recap.pad(11)) - 11), "11 is a pixel off");
        assertTrue(Recap.pad(13).stream().allMatch(s -> s.text().isBlank()));
    }

    @Test
    void theHeaderNamesTheMatchOfASeriesHowItEndedAndTheTime() {
        assertEquals("Match 2 of 5 · Red wins! · 1:42", Recap.header("Red wins!", new int[] {2, 5}, 2040));
        assertEquals("Stopped · 1:09", Recap.header("Stopped", new int[] {1, 1}, 1380), "a lone match does not say 1 of 1");
        assertEquals("Victory! · 0:35", Recap.header("Victory!", null, 700));
        assertEquals("Draw · 0:00", Recap.header("Draw", null, -5), "negative time is zero");
    }

    @Test
    void coOpIsATitleColumnTitlesAndEveryoneByDamageDealt() {
        var stats = List.of(
                new Stat("Osadar932", "", 1, 0, 0, 47.8, 21, 3.8),
                new Stat("MCBot", "", 9, 0, 1, 212.2, 39.2, 26.9),
                new Stat("FlamableChkn", "", 0, 0, 1, 30.8, 23.5, 3.5));
        var lines = Recap.table("Stopped · 1:09", List.of(), List.of(), stats);
        assertEquals("Stopped · 1:09", plain(lines.get(0)));
        assertTrue(lines.get(0).get(0).bold());
        assertEquals("gold", lines.get(0).get(0).color());
        var titles = lines.get(1);
        assertEquals("Kills Downs Dealt Taken Healed", plain(titles).replaceAll(" +", " ").trim());
        assertTrue(titles.stream().filter(s -> !s.text().isBlank()).allMatch(s -> s.color().equals("gray")));
        var rows = lines.subList(1, lines.size());
        assertEquals(4, rows.size());
        aligned(rows, "co-op");
        var bot = lines.get(2);
        assertTrue(plain(bot).startsWith("MCBot"), plain(bot));
        assertTrue(plain(lines.get(3)).startsWith("Osadar932") && plain(lines.get(4)).startsWith("FlamableChkn"));
        assertEquals("MCBot 9 1 212 39 27 ★", plain(bot).replaceAll(" +", " ").trim());
        assertEquals("gold", cell(bot, "212").color());
        assertTrue(cell(bot, "212").bold());
        assertEquals("gold", cell(bot, "★").color());
        assertTrue(!cell(bot, "★").bold());
        assertEquals("white", cell(bot, "9").color());
        assertEquals("red", cell(bot, "1").color());
        assertEquals("green", cell(bot, "27").color());
        var osa = lines.get(3);
        assertEquals("dark_gray", cell(osa, "0").color());
        assertEquals("yellow", cell(osa, "48").color());
        assertTrue(!cell(osa, "48").bold());
        assertEquals("gray", cell(osa, "21").color());
        assertEquals("white", cell(osa, "Osadar932").color());
        String hover = cell(bot, "MCBot").hover();
        assertNotNull(hover);
        assertTrue(hover.contains("212.2") && hover.contains("39.2") && hover.contains("26.9") && hover.contains("9 mobs"), hover);
        assertTrue(bot.stream().filter(s -> !s.text().isBlank()).allMatch(s -> hover.equals(s.hover())), "the whole row hovers alike");
        assertTrue(lines.get(4).stream().noneMatch(s -> s.text().contains("★")), "one star");
        var idle = Recap.table("Victory!", List.of(), List.of(), List.of(new Stat("Ann", "", 5, 0, 0, 0, 0, 0)));
        assertTrue(idle.stream().noneMatch(l -> plain(l).contains("★")), "no star for no damage");
    }

    @Test
    void teamsShowEachTeamsTotalsThenItsPlayersIndented() {
        var stats = List.of(
                new Stat("Ann", "red", 0, 1, 1, 34.5, 28, 12),
                new Stat("Cy", "red", 2, 0, 0, 10, 4, 0),
                new Stat("Bot", "blue", 1, 1, 1, 40.25, 44.5, 20));
        var extra = List.<List<Seg>>of(List.of(new Seg("Red 1", "red", true), new Seg(" · ", "gray", false), new Seg("Blue 0", "blue", true)));
        var lines = Recap.table("Match 1 of 3 · Red wins! · 0:50", extra, List.of("red", "blue"), stats);
        assertEquals("Red 1 · Blue 0", plain(lines.get(1)), "the extra lines after the title");
        var rows = lines.subList(2, lines.size());
        assertEquals(6, rows.size(), "titles, two team rows, three players");
        aligned(rows, "teams");
        var red = lines.get(3);
        assertEquals("Red 3 1 45 32 12", plain(red).replaceAll(" +", " ").trim());
        assertEquals("red", cell(red, "Red").color());
        assertTrue(cell(red, "Red").bold());
        assertTrue(plain(lines.get(4)).trim().startsWith("Ann") && plain(lines.get(5)).trim().startsWith("Cy"));
        assertTrue(plain(lines.get(4)).startsWith(" "));
        assertEquals("red", cell(lines.get(4), "Ann").color());
        assertTrue(plain(lines.get(6)).trim().startsWith("Blue") && plain(lines.get(7)).contains("★"));
        var hover = cell(lines.get(7), "Bot").hover();
        assertTrue(hover.contains("1 mob") && hover.contains("1 player"), hover);
        var team = cell(lines.get(3), "Red").hover();
        assertTrue(team.startsWith("Red (team)"), team);
        var empty = Recap.table("Draw", List.of(), List.of("red", "blue"), List.of(new Stat("Ann", "red", 0, 0, 0, 0, 0, 0)));
        assertTrue(empty.stream().anyMatch(l -> plain(l).trim().startsWith("Blue")), "a team with nobody left still shows");
    }

    @Test
    void aPlayerOnNoListedTeamIsShownAtTheEndInWhite() {
        var lines = Recap.table("t", List.of(), List.of("red"), List.of(new Stat("Ann", "red", 1, 0, 0, 5, 0, 0), new Stat("Zed", "green", 0, 0, 0, 1, 0, 0)));
        var last = lines.get(lines.size() - 1);
        assertTrue(plain(last).startsWith("Zed"), plain(last));
        assertEquals("white", cell(last, "Zed").color());
    }

    @Test
    void eightAgainstEightWithLongNamesStaysInsideTheChat() {
        var stats = new ArrayList<Stat>();
        for (int i = 0; i < 8; i++) {
            stats.add(new Stat("Wwwwwwwwwwwwww" + i + "m", "red", 99, 9, 9, 9999.9, 999, 999));
            stats.add(new Stat("Mmmmmmmmmmmmmm" + i + "w", "blue", 9, 99, 9, 999, 9999.9, 99));
        }
        var lines = Recap.table("Match 3 of 5 · Blue wins! · 12:41", List.of(), List.of("red", "blue"), stats);
        for (var line : lines.subList(1, lines.size()))
            assertTrue(width(line) <= Recap.CHAT_WIDTH, "fits the chat: " + width(line) + " for '" + plain(line) + "'");
        aligned(lines.subList(1, lines.size()), "eight a side");
    }
}
