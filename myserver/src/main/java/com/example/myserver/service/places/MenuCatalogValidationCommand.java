package com.example.myserver.service.places;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

/** Explicit offline CLI. Never launches Spring and never writes the manifest or changes approvals. */
public final class MenuCatalogValidationCommand {
    private MenuCatalogValidationCommand() {}
    public static void main(String[] args) { System.exit(execute(args, System.out)); }

    static int execute(String[] args, PrintStream output) {
        try {
            if (args.length != 1 && !(args.length == 3 && "--as-of".equals(args[1])))
                throw new IllegalArgumentException("Usage: menuCatalogValidate <local-json-path> [--as-of YYYY-MM-DD]");
            ZoneId zone = ZoneId.of("Asia/Seoul");
            Clock clock = args.length == 3
                    ? Clock.fixed(LocalDate.parse(args[2]).atStartOfDay(zone).toInstant(), zone) : Clock.system(zone);
            var report = ReviewedMenuCatalogReader.read(Path.of(args[0]), clock).report();
            output.println(ReviewedMenuCatalogReader.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
            return 0;
        } catch (Exception error) {
            try {
                String reason = error instanceof IllegalArgumentException ? error.getMessage() : "메뉴 자료 검증을 완료하지 못했습니다.";
                output.println(ReviewedMenuCatalogReader.mapper().writeValueAsString(Map.of("valid", false, "error", reason == null ? "Invalid input" : reason)));
            } catch (Exception ignored) { output.println("{\"valid\":false,\"error\":\"Validation failed\"}"); }
            return 2;
        }
    }
}
