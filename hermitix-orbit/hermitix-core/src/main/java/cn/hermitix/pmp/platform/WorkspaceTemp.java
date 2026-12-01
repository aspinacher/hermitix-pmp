package cn.hermitix.pmp.platform;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Enforces an explicit, writable temporary-directory boundary. */
public final class WorkspaceTemp {
    public static final String ENV_NAME = "HERMITIX_TMP_DIR";

    private WorkspaceTemp() {
    }

    public static Path configureFromEnvironment() {
        Path root = resolveRequired(System.getenv());
        probeWritable(root);
        System.setProperty("java.io.tmpdir", root.toString());
        return root;
    }

    public static Path verifyConfigured(Map<String, String> environment) {
        Path root = resolveRequired(environment);
        String effective = System.getProperty("java.io.tmpdir");
        if (effective == null || effective.isBlank()) {
            throw new IllegalStateException("java.io.tmpdir is not configured");
        }
        Path effectivePath = toRealDirectory(Path.of(effective));
        if (!effectivePath.startsWith(root)) {
            throw new IllegalStateException(
                    "java.io.tmpdir must be inside " + ENV_NAME + ": " + effectivePath);
        }
        return root;
    }

    static Path resolveRequired(Map<String, String> environment) {
        String value = environment.get(ENV_NAME);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(ENV_NAME + " must point to an explicit workspace directory");
        }
        return toRealDirectory(Path.of(value));
    }

    private static Path toRealDirectory(Path candidate) {
        try {
            Path absolute = candidate.toAbsolutePath().normalize();
            Files.createDirectories(absolute);
            Path real = absolute.toRealPath();
            if (!Files.isDirectory(real)) {
                throw new IllegalStateException(ENV_NAME + " is not a directory: " + real);
            }
            return real;
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot initialize " + ENV_NAME + ": " + candidate, exception);
        }
    }

    private static void probeWritable(Path root) {
        Path probe = null;
        try {
            probe = Files.createTempFile(root, "hermitix-write-", ".probe");
        } catch (IOException exception) {
            throw new IllegalStateException("Temporary directory is not writable: " + root, exception);
        } finally {
            if (probe != null) {
                try {
                    Files.deleteIfExists(probe);
                } catch (IOException exception) {
                    throw new IllegalStateException("Cannot remove temporary probe: " + probe, exception);
                }
            }
        }
    }
}
