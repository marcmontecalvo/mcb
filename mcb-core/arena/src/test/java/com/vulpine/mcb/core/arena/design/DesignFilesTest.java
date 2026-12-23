package com.vulpine.mcb.core.arena.design;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vulpine.mcb.core.Golden;
import com.vulpine.mcb.core.arena.plan.PlanJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The plan files the lab reads offline ({@code arenas/<design>.json}) are generated from the designs, never written by hand. */
class DesignFilesTest {
    /** The repository's arena folder: the golden folder is mcb-core/golden. */
    private static Path arenas() {
        return Golden.dir().toAbsolutePath().getParent().getParent().resolve("arenas");
    }

    @Test
    void aPlanFileIsTheDesignWithItsDescriptionInCanonicalText() {
        for (String name : Designs.NAMES) {
            String text = DesignFiles.text(name);
            var plan = PlanJson.parse(text);
            assertEquals(Designs.description(name), plan.description(), name + " says what it is");
            assertEquals(Designs.build(name).withDescription(plan.description()), plan, name + " round-trips");
            assertEquals(text, PlanJson.toJson(plan), name + " is canonical");
        }
    }

    @Test
    void writingMakesOneFilePerDesignAndNothingElse(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("kits.json"), "{}");
        DesignFiles.write(dir);
        for (String name : Designs.NAMES) {
            assertEquals(DesignFiles.text(name), Files.readString(dir.resolve(name + ".json"), StandardCharsets.UTF_8));
        }
        assertEquals("{}", Files.readString(dir.resolve("kits.json")), "other files are left alone");
        assertFalse(Files.exists(dir.resolve("lobby.json")), "the lobby is not an arena");
    }

    @Test
    void mainWritesToTheFolderItIsGiven(@TempDir Path dir) throws IOException {
        DesignFiles.main(new String[] {dir.toString()});
        assertTrue(Files.exists(dir.resolve("vault.json")));
    }

    @Test
    void mainNeedsAFolder() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> DesignFiles.main(new String[0]));
    }

    @Test
    void theCommittedPlanFilesAreWhatTheDesignsMake() throws IOException {
        for (String name : Designs.NAMES) {
            Path file = arenas().resolve(name + ".json");
            assertTrue(Files.exists(file), file + " is missing: run gradlew -p mcb-core :arena:generateArenaPlans");
            assertEquals(
                    DesignFiles.text(name),
                    Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n"),
                    "arenas/" + name + ".json is stale: run gradlew -p mcb-core :arena:generateArenaPlans");
        }
    }

    @Test
    void theCommittedFormOptionsAreWhatTheDesignerAccepts() throws IOException {
        Path file = arenas().resolve(DesignFiles.FORM);
        assertTrue(Files.exists(file), file + " is missing: run gradlew -p mcb-core :arena:generateArenaPlans");
        assertEquals(DesignFiles.formText(), Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }
}
