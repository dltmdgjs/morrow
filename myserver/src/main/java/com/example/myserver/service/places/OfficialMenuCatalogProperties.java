package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Empty by default. Operator-reviewed official sources only; no scraped Google content. */
@Component
@ConfigurationProperties(prefix = "app.dining.official-menu-catalog")
public class OfficialMenuCatalogProperties {
    private List<String> allowedSourceHosts = List.of();
    private List<Entry> entries = List.of();
    private String catalogPath = "";
    private boolean developmentPreviewEnabled;
    public List<String> getAllowedSourceHosts() { return allowedSourceHosts; }
    public void setAllowedSourceHosts(List<String> value) { allowedSourceHosts = value; }
    public List<Entry> getEntries() { return entries; }
    public void setEntries(List<Entry> value) { entries = value; }
    /** Local reviewed JSON only. Empty preserves the existing deployment configuration. */
    public String getCatalogPath() { return catalogPath; }
    public void setCatalogPath(String value) { catalogPath = value; }
    /** Opt-in only; the runtime additionally requires the local-dining profile and an exact loopback bind address. */
    public boolean isDevelopmentPreviewEnabled() { return developmentPreviewEnabled; }
    public void setDevelopmentPreviewEnabled(boolean value) { developmentPreviewEnabled = value; }
    public record Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                        LocalDate checkedAt, LocalDate expiresAt, BigDecimal calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        String portionStatus, String nutritionSourceUrl, boolean developmentPreview, String useBasis,
                        String menuScope, String brandId) {
        public Entry {
            if (portionStatus == null) portionStatus = "KNOWN";
            if (useBasis == null) useBasis = developmentPreview ? "DEVELOPMENT_PREVIEW" : "APPROVED_SOURCE";
            if (menuScope == null) menuScope = "BRANCH_REVIEWED";
            if (nutritionSourceUrl == null && (calories != null || carbohydrate != null || protein != null || fat != null))
                nutritionSourceUrl = sourceUrl;
        }
        public Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                LocalDate checkedAt, LocalDate expiresAt, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                String portionStatus, String nutritionSourceUrl, boolean developmentPreview, String useBasis) {
            this(placeId, menuId, name, portion, sourceUrl, checkedAt, expiresAt, calories,
                    carbohydrate, protein, fat, portionStatus, nutritionSourceUrl, developmentPreview, useBasis, null, null);
        }
        public Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                LocalDate checkedAt, LocalDate expiresAt, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                String portionStatus, String nutritionSourceUrl, boolean developmentPreview) {
            this(placeId, menuId, name, portion, sourceUrl, checkedAt, expiresAt, calories,
                    carbohydrate, protein, fat, portionStatus, nutritionSourceUrl, developmentPreview, null);
        }
        /** Existing reviewed-entry callers remain strict and never acquire a preview marker implicitly. */
        public Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                LocalDate checkedAt, LocalDate expiresAt, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                String portionStatus, String nutritionSourceUrl) {
            this(placeId, menuId, name, portion, sourceUrl, checkedAt, expiresAt, calories,
                    carbohydrate, protein, fat, portionStatus, nutritionSourceUrl, false);
        }
        /** Original configuration and Java caller compatibility. */
        public Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                LocalDate checkedAt, LocalDate expiresAt, Integer calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
            this(placeId, menuId, name, portion, sourceUrl, checkedAt, expiresAt,
                    calories == null ? null : BigDecimal.valueOf(calories),
                    carbohydrate, protein, fat, "KNOWN", null, false);
        }
    }
}
