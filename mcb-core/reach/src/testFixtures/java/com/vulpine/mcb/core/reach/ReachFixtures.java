package com.vulpine.mcb.core.reach;

import com.vulpine.mcb.core.world.WorldView;
import java.nio.file.Path;

/** Test equipment: a {@link ReachWorld} over vanilla shapes and the committed block pack. */
public final class ReachFixtures {
    private static volatile BlockTable pack;

    private ReachFixtures() {}

    /** The committed KnowledgeDump pack ({@code golden/reach/pack}), read once per JVM. */
    public static BlockTable blocks() {
        BlockTable table = pack;
        if (table == null) {
            // The build hands the golden folder to the test JVM as mcb.golden (base's Golden reads the same property).
            String dir = System.getProperty("mcb.golden");
            if (dir == null) throw new IllegalStateException("mcb.golden is not set: run tests through Gradle");
            table = BlockTable.fromPackDir(Path.of(dir).resolve("reach").resolve("pack"));
            pack = table;
        }
        return table;
    }

    /** A MemoryWorld (or any view) as reach reads it: vanilla shapes, the golden pack. */
    public static ReachWorld world(WorldView view) {
        return new ReachWorld(view, ShapeTable.vanilla(), blocks());
    }

    /** The same with its reads counted. */
    public static ReachWorld world(WorldView view, Effort effort) {
        return new ReachWorld(view, ShapeTable.vanilla(), blocks(), effort);
    }
}
