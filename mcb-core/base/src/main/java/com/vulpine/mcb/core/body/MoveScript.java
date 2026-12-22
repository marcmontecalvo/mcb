package com.vulpine.mcb.core.body;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/**
 * One move as a file, in the one format the live body and the simulator share: JSON lines, a header, then a row
 * per tick. A row holds the controls held for that tick and, in a recording, what was seen of the body after it.
 * The live recorder writes it from the controls it is handed and the body it observes; the simulator replays the
 * held columns and reports the first tick whose state differs, so a measured move is a regression test.
 * See docs/MOVEMENT_RULES.md.
 */
public record MoveScript(Header header, List<Row> rows) {
    public static final String FORMAT = "mcb-move-script";
    public static final int VERSION = 1;
    private static final Gson GSON = new Gson();

    /**
     * What the file says about itself. {@code world} is the blocks around the move as fills (air is not listed:
     * a cell no fill covers is air); {@code note} is free text.
     */
    public record Header(String game, String java, long seed, Start start, List<Fill> world, String note, Gear gear,
                         Setup setup) {
        /** A header with nothing worn and no frost (what a recording of plain ground has). */
        public Header(String game, String java, long seed, Start start, List<Fill> world, String note) {
            this(game, java, seed, start, world, note, null, null);
        }

        /** A header with gear and no scene setup. */
        public Header(String game, String java, long seed, Start start, List<Fill> world, String note, Gear gear) {
            this(game, java, seed, start, world, note, gear, null);
        }
    }

    /**
     * The scene the body starts in, beyond blocks: worn and carried items, effects, the fall already taken and the
     * stance. {@code effects} maps a potion name (speed, slowness, jump_boost, levitation, slow_falling,
     * dolphins_grace) to its amplifier; {@code fallDistance} is the distance the body has already fallen.
     * {@code useTicks} is how long a use of the held item lasts when it is the last one of its stack (32 for food),
     * and 0 when the use goes on for as long as the key is held. {@code effectTicks} maps an effect that runs out
     * to the ticks it had left; one not in it never does.
     */
    public record Setup(boolean elytra, int depthStrider, int riptide, int featherFalling, int food, double fallDistance,
                        java.util.Map<String, Integer> effects, boolean crawling,
                        int soulSpeed, int swiftSneak, int useTicks, java.util.Map<String, Integer> effectTicks) {
        /** A scene whose item use never runs out and whose effects last past its end. */
        public Setup(boolean elytra, int depthStrider, int riptide, int featherFalling, int food, double fallDistance,
                     java.util.Map<String, Integer> effects, boolean crawling, int soulSpeed, int swiftSneak) {
            this(elytra, depthStrider, riptide, featherFalling, food, fallDistance, effects, crawling, soulSpeed,
                    swiftSneak, 0, null);
        }

        /** A scene whose effects last past its end. */
        public Setup(boolean elytra, int depthStrider, int riptide, int featherFalling, int food, double fallDistance,
                     java.util.Map<String, Integer> effects, boolean crawling, int soulSpeed, int swiftSneak, int useTicks) {
            this(elytra, depthStrider, riptide, featherFalling, food, fallDistance, effects, crawling, soulSpeed,
                    swiftSneak, useTicks, null);
        }
    }

    /** What the body wears and carries into the move: leather boots (they stand on powder snow) and its freeze ticks. */
    public record Gear(boolean leatherBoots, int ticksFrozen) {}

    /** The body before the first tick (feet position, look, velocity). */
    public record Start(double x, double y, double z, double yaw, boolean onGround, double vx, double vy, double vz,
                        double pitch) {
        /** A start looking level ({@code pitch} 0). */
        public Start(double x, double y, double z, double yaw, boolean onGround, double vx, double vy, double vz) {
            this(x, y, z, yaw, onGround, vx, vy, vz, 0);
        }
    }

    /** A box of one block state, corners inclusive. */
    public record Fill(int x1, int y1, int z1, int x2, int y2, int z2, String state) {}

    /**
     * The controls held for one tick; {@code turn} is a yaw change and {@code tilt} a pitch change (positive looks
     * down), both in degrees. {@code act} is a one-tick item action ("wind_charge", "firework", "trident", ...),
     * null for none.
     */
    public record Held(double forward, double strafe, double turn, boolean jump, boolean sprint, boolean sneak, boolean use,
                       double tilt, String act) {
        public static final Held NONE = new Held(0, 0, 0, false, false, false, false);

        /** Controls with no look tilt and no item action. */
        public Held(double forward, double strafe, double turn, boolean jump, boolean sprint, boolean sneak, boolean use) {
            this(forward, strafe, turn, jump, sprint, sneak, use, 0, null);
        }

        /** These controls held for {@code ticks} ticks: the item action happens once, on the first of them. */
        public List<Held> over(int ticks) {
            var after = new Held(forward, strafe, turn, jump, sprint, sneak, use, tilt, null);
            return IntStream.range(0, ticks).mapToObj(i -> i == 0 ? this : after).toList();
        }
    }

    /** The body after one tick. */
    public record Seen(double x, double y, double z, double vx, double vy, double vz, boolean onGround, String pose,
                       boolean sprinting, Integer frozen, Double health, Double fallDistance, Double pitch) {
        /** A state with health and fall distance but no look pitch. */
        public Seen(double x, double y, double z, double vx, double vy, double vz, boolean onGround, String pose,
                    boolean sprinting, Integer frozen, Double health, Double fallDistance) {
            this(x, y, z, vx, vy, vz, onGround, pose, sprinting, frozen, health, fallDistance, null);
        }

        /** A state with the freeze ticks but no health or fall distance (null: not recorded, so not compared). */
        public Seen(double x, double y, double z, double vx, double vy, double vz, boolean onGround, String pose,
                    boolean sprinting, Integer frozen) {
            this(x, y, z, vx, vy, vz, onGround, pose, sprinting, frozen, null, null, null);
        }

        /** A state without the freeze ticks ({@code frozen} null: not recorded, so a replay does not compare it). */
        public Seen(double x, double y, double z, double vx, double vy, double vz, boolean onGround, String pose, boolean sprinting) {
            this(x, y, z, vx, vy, vz, onGround, pose, sprinting, null, null, null, null);
        }
    }

    /** One tick. {@code seen} is null in a script that is only to be replayed. */
    public record Row(int tick, Held held, Seen seen) {}

    public void write(Writer out) {
        try {
            JsonObject head = new JsonObject();
            head.addProperty("format", FORMAT);
            head.addProperty("version", VERSION);
            GSON.toJsonTree(header).getAsJsonObject().entrySet().forEach(e -> head.add(e.getKey(), e.getValue()));
            out.write(GSON.toJson(head));
            out.write('\n');
            for (Row row : rows) {
                out.write(GSON.toJson(row));
                out.write('\n');
            }
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads a script; a file that is not one, or is damaged, is refused with the line it fails on. */
    public static MoveScript read(Reader in) {
        try (var lines = new BufferedReader(in)) {
            String first = lines.readLine();
            if (first == null || first.isBlank()) throw new IllegalArgumentException("move script has no header line");
            JsonObject head = parse(first, 1);
            String format = head.has("format") ? head.get("format").getAsString() : null;
            if (!FORMAT.equals(format)) throw new IllegalArgumentException("not a move script: format is " + format);
            int version = head.has("version") ? head.get("version").getAsInt() : 0;
            if (version != VERSION) throw new IllegalArgumentException("move script version " + version + " is not " + VERSION);
            Header header;
            try {
                header = GSON.fromJson(head, Header.class);
            } catch (JsonParseException e) {
                throw new IllegalArgumentException("move script header is damaged: " + e.getMessage(), e);
            }
            var rows = new ArrayList<Row>();
            String line;
            for (int n = 2; (line = lines.readLine()) != null; n++) {
                if (line.isBlank()) continue;
                Row row;
                try {
                    row = GSON.fromJson(parse(line, n), Row.class);
                } catch (JsonParseException e) {
                    throw new IllegalArgumentException("move script line " + n + " is damaged: " + e.getMessage(), e);
                }
                if (row == null || row.held() == null) throw new IllegalArgumentException("move script line " + n + " has no held controls");
                if (row.tick() != rows.size()) {
                    throw new IllegalArgumentException("move script line " + n + ": tick " + row.tick() + " follows " + rows.size() + " rows");
                }
                rows.add(row);
            }
            return new MoveScript(header, List.copyOf(rows));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonObject parse(String line, int number) {
        try {
            return JsonParser.parseString(line).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalArgumentException("move script line " + number + " is not a JSON object", e);
        }
    }
}
