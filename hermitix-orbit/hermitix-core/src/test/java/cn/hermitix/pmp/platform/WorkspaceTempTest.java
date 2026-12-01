package cn.hermitix.pmp.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceTempTest {
    private final String originalTemp = System.getProperty("java.io.tmpdir");

    @TempDir
    Path testRoot;

    @AfterEach
    void restoreTempProperty() {
        System.setProperty("java.io.tmpdir", originalTemp);
    }

    @Test
    void requiresExplicitDirectory() {
        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> WorkspaceTemp.resolveRequired(Map.of()));
        assertTrue(error.getMessage().contains(WorkspaceTemp.ENV_NAME));
    }

    @Test
    void rejectsBlankDirectory() {
        assertThrows(
                IllegalStateException.class,
                () -> WorkspaceTemp.resolveRequired(Map.of(WorkspaceTemp.ENV_NAME, " ")));
    }

    @Test
    void acceptsEffectiveTempInsideWorkspaceRoot() throws Exception {
        Path root = testRoot.resolve("workspace");
        Path effective = root.resolve("java");
        System.setProperty("java.io.tmpdir", effective.toString());

        Path resolved = WorkspaceTemp.verifyConfigured(Map.of(WorkspaceTemp.ENV_NAME, root.toString()));

        assertEquals(root.toRealPath(), resolved);
        assertTrue(Files.isDirectory(effective));
    }

    @Test
    void rejectsEffectiveTempOutsideWorkspaceRoot() {
        Path root = testRoot.resolve("workspace");
        Path outside = testRoot.resolve("outside");
        System.setProperty("java.io.tmpdir", outside.toString());

        assertThrows(
                IllegalStateException.class,
                () -> WorkspaceTemp.verifyConfigured(Map.of(WorkspaceTemp.ENV_NAME, root.toString())));
    }
}
