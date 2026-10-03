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
    public List<String> getAllowedSourceHosts() { return allowedSourceHosts; }
    public void setAllowedSourceHosts(List<String> value) { allowedSourceHosts = value; }
    public List<Entry> getEntries() { return entries; }
    public void setEntries(List<Entry> value) { entries = value; }
    public record Entry(String placeId, String menuId, String name, String portion, String sourceUrl,
                        LocalDate checkedAt, LocalDate expiresAt, Integer calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {}
}
