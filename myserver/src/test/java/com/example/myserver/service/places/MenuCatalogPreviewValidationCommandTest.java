package com.example.myserver.service.places;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

class MenuCatalogPreviewValidationCommandTest {
    @TempDir Path temporary;

    @Test void previewAndPublicCountsStaySeparateAndFileAndApprovalsStayUnchanged() throws Exception {
        Path path = temporary.resolve("pending.json");
        String facts = Files.readString(Path.of("dining/example-catalog.json")).replace("\"APPROVED\"", "\"PENDING\"");
        Files.writeString(path, facts);
        var output = new ByteArrayOutputStream();
        String[] args = {path.toString(), "--as-of", "2026-10-04"};
        assertThat(MenuCatalogPreviewValidationCommand.execute(args, new PrintStream(output))).isZero();
        var json = ReviewedMenuCatalogReader.mapper().readTree(output.toString(StandardCharsets.UTF_8));
        assertThat(json.path("mode").asText()).isEqualTo("OFFLINE_LOCAL_PREVIEW_CHECK");
        assertThat(json.path("approved").path("activePlaceMenuEntryCount").asInt()).isZero();
        assertThat(json.path("developmentPreview").path("activePlaceMenuEntryCount").asInt()).isEqualTo(3);
        assertThat(json.path("pendingPreviewEntryCount").asInt()).isEqualTo(3);
        assertThat(Files.readString(path)).isEqualTo(facts);
        var again = new ByteArrayOutputStream();
        assertThat(MenuCatalogPreviewValidationCommand.execute(args, new PrintStream(again))).isZero();
        assertThat(again.toByteArray()).isEqualTo(output.toByteArray());
    }

    @Test void expirationDoesNotReactivatePreview() throws Exception {
        var output = new ByteArrayOutputStream();
        assertThat(MenuCatalogPreviewValidationCommand.execute(new String[]{"dining/example-catalog.json", "--as-of", "2026-11-04"}, new PrintStream(output))).isZero();
        var json = ReviewedMenuCatalogReader.mapper().readTree(output.toString(StandardCharsets.UTF_8));
        assertThat(json.path("developmentPreview").path("activePlaceMenuEntryCount").asInt()).isZero();
    }

    @Test void invalidInputDoesNotExposeContents() throws Exception {
        Path path = temporary.resolve("invalid.json");
        Files.writeString(path, "not-json-confidential-fixture");
        var output = new ByteArrayOutputStream();
        assertThat(MenuCatalogPreviewValidationCommand.execute(new String[]{path.toString()}, new PrintStream(output))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).doesNotContain("confidential").contains("\"valid\":false");
        assertThat(MenuCatalogPreviewValidationCommand.execute(new String[]{}, new PrintStream(output))).isEqualTo(2);
    }
}
