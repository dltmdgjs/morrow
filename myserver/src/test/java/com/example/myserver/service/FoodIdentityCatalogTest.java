package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

class FoodIdentityCatalogTest {
    @Test
    void wholeNameAliasesNormalizeSpacesButDoNotMatchCompoundIngredients() {
        var leaf = food("beef-bulgogi", "소불고기", List.of("쇠고기 불고기"), List.of("소고기불고기"), List.of());
        var catalog = new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", List.of(leaf));

        assertThat(catalog.resolve(" 쇠고기\u00a0불고기 ")).contains(leaf);
        assertThat(catalog.resolve("소불고기덮밥")).isEmpty();
        assertThat(catalog.resolve("소고기")).isEmpty();
    }

    @Test
    void ambiguousGlobalAliasesAndCyclesFailAtLoadTime() {
        assertThatThrownBy(() -> new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", List.of(
                food("one", "하나", List.of("공통"), List.of(), List.of()),
                food("two", "둘", List.of("공 통"), List.of(), List.of()))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ambiguous alias");
        assertThatThrownBy(() -> new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", List.of(
                food("one", "하나", List.of(), List.of(), List.of("two")),
                food("two", "둘", List.of(), List.of(), List.of("one")))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cycle");
        assertThatThrownBy(() -> new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", List.of(
                food("one", "하나", List.of(), List.of(), List.of("missing")))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing child");
    }

    @Test
    void unsupportedVersionInvalidCalendarDateAndMismatchedReviewDateFailClosed() {
        var leaf = food("one", "하나", List.of(), List.of(), List.of());
        assertThatThrownBy(() -> new FoodIdentityCatalog("arbitrary-v1", List.of(leaf)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("policy version");
        assertThatThrownBy(() -> new FoodIdentityCatalog("reviewed-food-identities-2026-02-30-v1", List.of(leaf)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("version date");
        String mismatched = """
                {"schemaVersion":1,"policyVersion":"reviewed-food-identities-2026-11-07-v1",
                 "sourceDataset":"food-db-v1","reviewedOn":"2026-11-06",
                 "foods":[{"id":"one","label":"하나","aliases":[],"catalogNames":[],
                 "children":[],"representative":null}]}
                """;
        assertThatThrownBy(() -> new FoodIdentityCatalog(new ObjectMapper(),
                new ByteArrayResource(mismatched.getBytes(StandardCharsets.UTF_8)), true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("review date");
    }

    @Test
    void shippedReviewedCatalogLoadsAndKeepsParentsAndEmptyUnavailableLeavesExplicit() {
        var catalog = new FoodIdentityCatalog(new ObjectMapper(), true);
        assertThat(catalog.version()).isEqualTo("reviewed-food-identities-2026-11-07-v1");
        for (String name : List.of("불고기", "냉면", "김치", "계란", "두부")) {
            var parent = catalog.resolve(name).orElseThrow();
            assertThat(parent.parent()).as(name).isTrue();
            assertThat(parent.representative()).isNull();
            assertThat(catalog.groups(parent)).hasSizeLessThanOrEqualTo(FoodIdentityCatalog.MAX_GROUPS);
        }
    }

    static FoodIdentityCatalog.Food food(String id, String label, List<String> aliases,
            List<String> names, List<String> children) {
        return new FoodIdentityCatalog.Food(id, label, aliases, names, children, null);
    }
}
