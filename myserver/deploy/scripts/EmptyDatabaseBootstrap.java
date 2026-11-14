import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Standalone, operator-invoked guard. Never called by the normal application. */
public final class EmptyDatabaseBootstrap {
    private static final String JDBC_URL = "jdbc:mysql://db:3306/morrow?sslMode=PREFERRED"
            + "&serverTimezone=Asia/Seoul&characterEncoding=UTF-8&connectTimeout=5000&socketTimeout=5000";
    private static final String LOCK = "morrow_empty_database_bootstrap";
    private static volatile Process child;

    private EmptyDatabaseBootstrap() {}

    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(EmptyDatabaseBootstrap::stopChild));
        try {
            bootstrap();
            System.out.println("Bootstrap complete: new schema and public food/exercise masters verified.");
        } catch (Exception failure) {
            // Do not print JDBC URLs, credentials, exception messages or private records.
            System.err.println("Bootstrap refused or failed. No automatic reset is performed."
                    + " Review initialization logs and the database before any further action.");
            System.exit(1);
        }
    }

    private static void bootstrap() throws Exception {
        require("EMPTY_NEW_DATABASE_ONLY".equals(System.getenv("MORROW_BOOTSTRAP_CONFIRM")));
        Path food = publicCsv("food-master-v1.csv", 20L * 1024 * 1024);
        Path exercise = publicCsv("exercise-master-v1.csv", 1024L * 1024);
        Path passwordFile = Path.of("/run/secrets/DB_PASSWORD");
        require(Files.isRegularFile(passwordFile) && Files.size(passwordFile) <= 1024);
        String password = Files.readString(passwordFile).strip();
        require(!password.isBlank());

        // Host, schema and application DB user are fixed; ambient developer DB_URL
        // or root credentials can never redirect this initialization command.
        try (Connection connection = DriverManager.getConnection(JDBC_URL, "morrow", password)) {
            require("MySQL".equals(connection.getMetaData().getDatabaseProductName()));
            require("morrow".equals(connection.getCatalog()));
            require(number(connection, "SELECT GET_LOCK(?, 0)", LOCK) == 1);
            try {
                // Includes views. Routines/events are checked separately as well.
                require(number(connection,
                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()") == 0);
                require(number(connection,
                        "SELECT COUNT(*) FROM information_schema.routines WHERE routine_schema = DATABASE()") == 0);
                require(number(connection,
                        "SELECT COUNT(*) FROM information_schema.events WHERE event_schema = DATABASE()") == 0);

                Path classpath = Files.createTempDirectory("morrow-bootstrap-");
                Path data = Files.createDirectory(classpath.resolve("data"));
                // No mounted .properties, classes, jars or symlinks enter loader.path.
                Files.copy(food, data.resolve("food-master-v1.csv"));
                Files.copy(exercise, data.resolve("exercise-master-v1.csv"));
                startApplication(classpath);
                awaitReady();
                require(number(connection, "SELECT COUNT(*) FROM food_masters WHERE source_dataset = ?",
                        "food-db-v1") == 19_495);
                require(number(connection, "SELECT COUNT(*) FROM exercise_masters") == 80);
                require(stopChild());
            } finally {
                stopChild();
                number(connection, "SELECT RELEASE_LOCK(?)", LOCK);
            }
        }
    }

    private static Path publicCsv(String name, long maxBytes) throws IOException {
        Path path = Path.of("/opt/morrow/import/data", name);
        require(Files.isDirectory(path.getParent(), LinkOption.NOFOLLOW_LINKS));
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS));
        require(Files.size(path) > 0 && Files.size(path) <= maxBytes);
        return path;
    }

    private static long number(Connection connection, String sql, String... parameters) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(5);
            for (int i = 0; i < parameters.length; i++) statement.setString(i + 1, parameters[i]);
            try (ResultSet result = statement.executeQuery()) {
                require(result.next());
                long value = result.getLong(1);
                require(!result.wasNull());
                return value;
            }
        }
    }

    private static void startApplication(Path classpath) throws IOException {
        child = new ProcessBuilder(List.of(
                "java", "-Xms64m", "-Xmx384m", "-XX:MaxMetaspaceSize=192m",
                "-Dloader.path=" + classpath + "/",
                "-Dloader.config.location=file:/dev/null",
                "-cp", "/opt/morrow/app.jar",
                "org.springframework.boot.loader.launch.PropertiesLauncher",
                "--spring.profiles.active=cloud",
                "--spring.config.import=configtree:/run/secrets/",
                "--spring.datasource.url=" + JDBC_URL,
                "--spring.datasource.username=morrow",
                "--spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
                "--spring.jpa.hibernate.ddl-auto=update",
                "--food-master.import.enabled=true",
                "--exercise-master.import.enabled=true",
                "--server.address=127.0.0.1", "--server.port=8081"))
                .inheritIO().start();
    }

    private static void awaitReady() throws Exception {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8081/healthz"))
                .timeout(Duration.ofSeconds(3)).GET().build();
        long deadline = System.nanoTime() + Duration.ofMinutes(5).toNanos();
        while (System.nanoTime() < deadline) {
            require(child != null && child.isAlive());
            try {
                HttpResponse<String> result = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (result.statusCode() == 200 && result.body().replaceAll("\\s+", "")
                        .equals("{\"status\":\"UP\"}")) return;
            } catch (IOException notReady) {
                // Only loopback readiness is retried; no provider calls or schema resets.
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("Initialization did not become ready.");
    }

    private static synchronized boolean stopChild() {
        Process running = child;
        if (running == null || !running.isAlive()) return true;
        running.destroy();
        try {
            if (running.waitFor(30, TimeUnit.SECONDS)) return true;
            running.destroyForcibly();
            running.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            running.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalStateException("Initialization safety check failed.");
    }
}
