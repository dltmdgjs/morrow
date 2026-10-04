package com.example.myserver.service.places;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** Offline preview check only: no server, database, credentials, provider calls or approval edits. */
public final class MenuCatalogPreviewValidationCommand {
    private MenuCatalogPreviewValidationCommand() {}
    public static void main(String[] args) { System.exit(execute(args, System.out)); }

    static int execute(String[] args, PrintStream output) {
        try {
            if (args.length != 1 && !(args.length == 3 && "--as-of".equals(args[1])))
                throw new IllegalArgumentException("Expected local JSON path and optional --as-of date");
            ZoneId zone = ZoneId.of("Asia/Seoul");
            Clock clock = args.length == 3
                    ? Clock.fixed(LocalDate.parse(args[2]).atStartOfDay(zone).toInstant(), zone) : Clock.system(zone);
            Path path = Path.of(args[0]);
            var approved = ReviewedMenuCatalogReader.read(path, clock);
            var preview = ReviewedMenuCatalogReader.readForDevelopmentPreview(path, clock);
            if (!approved.report().sha256().equals(preview.report().sha256()))
                throw new IllegalArgumentException("Catalog changed during validation; retry with an immutable version");
            long pending = preview.document().sources().stream().filter(source -> "PENDING".equals(source.useApproval())).count();
            output.println(ReviewedMenuCatalogReader.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(
                    new Report("OFFLINE_LOCAL_PREVIEW_CHECK", approved.report(), preview.report(), pending,
                            preview.activeEntries().stream().filter(OfficialMenuCatalogProperties.Entry::developmentPreview).count())));
            return 0;
        } catch (Exception error) {
            // Do not echo arbitrary file contents, paths, argument values or source fragments.
            output.println("{\"valid\":false,\"error\":\"Local preview validation failed\"}");
            return 2;
        }
    }

    record Report(String mode, ReviewedMenuCatalogReader.ValidationReport approved,
                  ReviewedMenuCatalogReader.ValidationReport developmentPreview,
                  long pendingSourceCountUnchanged, long pendingPreviewEntryCount) {}
}
