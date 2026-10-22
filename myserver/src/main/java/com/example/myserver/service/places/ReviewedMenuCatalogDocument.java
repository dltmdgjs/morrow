package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Versioned operator-reviewed facts. This is not a crawler, nutrition estimator or branch-name matcher. */
public record ReviewedMenuCatalogDocument(
        int schemaVersion, String catalogVersion, List<String> allowedSourceHosts,
        List<Source> sources, List<Brand> brands, List<Menu> menus, List<Branch> branches,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        List<BrandMenuScope> brandMenuScopes) {
    public ReviewedMenuCatalogDocument(int schemaVersion, String catalogVersion, List<String> allowedSourceHosts,
            List<Source> sources, List<Brand> brands, List<Menu> menus, List<Branch> branches) {
        this(schemaVersion, catalogVersion, allowedSourceHosts, sources, brands, menus, branches, null);
    }
    public record Source(String id, String url, String publisher, String publicationVersion, String publicAccessibility,
                         String useApproval, LocalDate checkedAt, LocalDate expiresAt, FactsOnlyReview factsOnlyReview) {
        public Source(String id, String url, String publisher, String publicationVersion, String publicAccessibility,
                String useApproval, LocalDate checkedAt, LocalDate expiresAt) {
            this(id, url, publisher, publicationVersion, publicAccessibility, useApproval, checkedAt, expiresAt, null);
        }
    }
    /** Operator assessment of minimal public facts only; never a company licence or permission for original content. */
    public record FactsOnlyReview(String basis, String reviewId, List<String> scopes, String rationale,
                                  LocalDate checkedAt, LocalDate expiresAt) {}
    public record Brand(String id, String name) {}
    /** Explicit official standard-menu scope, not proof that any particular branch sells a menu. */
    public record BrandMenuScope(String id, String brandId, List<String> nameAliases,
            List<String> excludedNamePrefixes, List<String> menuIds, String sourceId,
            List<String> supportingSourceIds, String verificationStatus, LocalDate checkedAt, LocalDate expiresAt) {
        public BrandMenuScope {
            excludedNamePrefixes = excludedNamePrefixes == null ? List.of() : List.copyOf(excludedNamePrefixes);
            supportingSourceIds = supportingSourceIds == null ? List.of() : List.copyOf(supportingSourceIds);
        }
    }
    public record Menu(String id, String brandId, String name, String portion, String portionStatus,
                       String nutritionBasis, String calorieUnit, String macronutrientUnit,
                       BigDecimal calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                       String sourceId, String nutritionSourceId, String verificationStatus,
                       LocalDate checkedAt, LocalDate expiresAt, List<String> supportingSourceIds) {
        public Menu { supportingSourceIds = supportingSourceIds == null ? List.of() : List.copyOf(supportingSourceIds); }
        public Menu(String id, String brandId, String name, String portion, String portionStatus,
                String nutritionBasis, String calorieUnit, String macronutrientUnit,
                BigDecimal calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                String sourceId, String nutritionSourceId, String verificationStatus, LocalDate checkedAt, LocalDate expiresAt) {
            this(id, brandId, name, portion, portionStatus, nutritionBasis, calorieUnit, macronutrientUnit, calories,
                    carbohydrate, protein, fat, sourceId, nutritionSourceId, verificationStatus, checkedAt, expiresAt, List.of());
        }
    }
    public record Branch(String id, String brandId, String name, String placeId, String sourceId,
                         List<String> menuIds, String verificationStatus, LocalDate checkedAt, LocalDate expiresAt,
                         List<String> supportingSourceIds) {
        public Branch { supportingSourceIds = supportingSourceIds == null ? List.of() : List.copyOf(supportingSourceIds); }
        public Branch(String id, String brandId, String name, String placeId, String sourceId,
                List<String> menuIds, String verificationStatus, LocalDate checkedAt, LocalDate expiresAt) {
            this(id, brandId, name, placeId, sourceId, menuIds, verificationStatus, checkedAt, expiresAt, List.of());
        }
    }
}
