import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/**
 * Run from myserver: java deploy/tests/DockerContextAllowlistTest.java
 * Requires Java 17+ and a running Docker daemon. Reads only .dockerignore from
 * the checkout; every file sent to Docker is generated synthetic fixture data.
 * Uses FROM scratch, no RUN instruction, no registry push and no database.
 */
public final class DockerContextAllowlistTest {
    private DockerContextAllowlistTest() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 0) throw new IllegalArgumentException("Run from myserver without arguments.");
        Path ignore = Path.of(".dockerignore").toAbsolutePath().normalize();
        if (!Files.isRegularFile(ignore)) throw new IllegalStateException("Run this test from myserver.");

        Path temporary = Files.createTempDirectory("morrow-context-canary-");
        try {
            verify(ignore, temporary);
        } finally {
            // This exact directory was freshly created above and contains only
            // our fixture, local export and build log. Never prune Docker state.
            try (var paths = Files.walk(temporary)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void verify(Path ignore, Path temporary) throws Exception {
        Path context = Files.createDirectory(temporary.resolve("context"));
        Path output = temporary.resolve("output");
        Path log = temporary.resolve("docker-build.log");
        Files.copy(ignore, context.resolve(".dockerignore"));

        Map<String, String> allowed = new LinkedHashMap<>();
        allowed.put("Dockerfile", "FROM scratch\nCOPY . /\n");
        allowed.put("build.gradle", "// Synthetic build file.\n");
        allowed.put("settings.gradle", "// Synthetic settings file.\n");
        allowed.put("gradlew", "#!/bin/sh\nexit 0\n");
        allowed.put("gradle/wrapper/gradle-wrapper.jar", "Synthetic wrapper; never executed.\n");
        allowed.put("gradle/wrapper/gradle-wrapper.properties", "synthetic=true\n");
        allowed.put("src/main/java/com/example/myserver/controller/Allowed.java", "final class Allowed {}\n");
        allowed.put("src/main/java/com/example/myserver/future/nested/Added.java", "final class Added {}\n");
        allowed.put("src/main/resources/application.properties", "synthetic=true\n");
        allowed.put("src/main/resources/application-ai.properties", "synthetic=true\n");
        allowed.put("src/main/resources/application-cloud.properties", "synthetic=true\n");
        for (String json : new String[]{"food-catalog-review-v1.json", "food-identities-review-v1.json", "food-identities-v1.json"}) {
            allowed.put("src/main/resources/data/" + json, "{\"synthetic\":true}\n");
        }
        for (String prompt : new String[]{"ai-food-vision-system.txt", "ai-health-chat-system.txt", "ai-health-feedback-system.txt"}) {
            allowed.put("src/main/resources/prompts/" + prompt, "Synthetic public prompt.\n");
        }
        allowed.put("deploy/scripts/entrypoint.sh", "#!/bin/sh\nexit 0\n");
        allowed.put("deploy/scripts/EmptyDatabaseBootstrap.java", "final class EmptyDatabaseBootstrap {}\n");

        Set<String> blocked = Set.of(
                ".env", ".aws/credentials", "build/private.properties",
                "src/private.properties", "src/main/java/com/example/myserver/controller/private.env",
                "src/main/java/com/example/myserver/future/nested/private.properties",
                "src/main/resources/application-local.properties",
                "src/main/resources/data/food-master-v1.csv",
                "src/main/resources/data/exercise-master-v1.csv",
                "src/main/resources/data/unreviewed-catalog.json",
                "dining/local-server.properties", "deploy/secrets/DB_PASSWORD",
                "deploy/scripts/private.env", "deploy/scripts/init-secrets.sh",
                "deploy/aws/local.properties");
        for (var entry : allowed.entrySet()) fixture(context, entry.getKey(), entry.getValue());
        for (String path : blocked) fixture(context, path, "SYNTHETIC_CANARY=not-a-secret\n");

        Process build = new ProcessBuilder("docker", "build", "--no-cache", "--network=none",
                "--output", "type=local,dest=" + output, context.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!build.waitFor(60, TimeUnit.SECONDS)) {
            build.destroyForcibly();
            build.waitFor(5, TimeUnit.SECONDS);
            throw new IllegalStateException("Synthetic context build exceeded 60 seconds.");
        }
        if (build.exitValue() != 0) {
            // The log is from a synthetic scratch context and contains no
            // developer configuration, runtime credentials or application data.
            throw new IllegalStateException("Synthetic Docker build failed:\n" + Files.readString(log));
        }

        Set<String> expected = new TreeSet<>(allowed.keySet());
        expected.add(".dockerignore");
        Set<String> actual = new TreeSet<>();
        try (var paths = Files.walk(output)) {
            paths.filter(Files::isRegularFile).forEach(path -> actual.add(output.relativize(path).toString().replace('\\', '/')));
        }
        Set<String> unexpected = new TreeSet<>(actual);
        unexpected.removeAll(expected);
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(actual);
        if (!unexpected.isEmpty() || !missing.isEmpty()) {
            throw new IllegalStateException("Docker context allowlist mismatch. Unexpected filenames="
                    + unexpected + "; missing filenames=" + missing);
        }
        System.out.println("PASS: " + expected.size() + " allowed fixture files preserved; "
                + blocked.size() + " private/data canary files excluded. No real configuration or DB accessed.");
    }

    private static void fixture(Path context, String name, String content) throws IOException {
        Path target = context.resolve(name);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
    }
}
