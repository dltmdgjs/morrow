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
    public List<String> getAllowedSourceHosts() { return allowedSourceHosts; }
    public void setAllowedSourceHosts(List<String> value) { allowedSourceHosts = value; }
    public List<Entry> getEntries() { return entries; }
    public void setEntries(List<Entry> value) { entries = value; }
    /** Local reviewed JSON only. Empty preserves the existing deployment configuration. */
    public String getCatalogPath() { return catalogPath; }
    public void setCatalogPath(String value) { catalogPath = value; }
    public record Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                        LocalDate checkedAt, LocalDate expiresAt, BigDecimal calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        String portionStatus, String nutritionSourceUrl) {
        public Entry {
            if (portionStatus == null) portionStatus = "KNOWN";
            if (nutritionSourceUrl == null && (calories != null || carbohydrate != null || protein != null || fat != null))
                nutritionSourceUrl = sourceUrl;
        }
        /** Original configuration and Java caller compatibility. */
        public Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                LocalDate checkedAt, LocalDate expiresAt, Integer calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
            this(placeId, menuId, name, portion, sourceUrl, checkedAt, expiresAt,
                    calories == null ? null : BigDecimal.valueOf(calories),
                    carbohydrate, protein, fat, "KNOWN", null);
        }
    }
}
