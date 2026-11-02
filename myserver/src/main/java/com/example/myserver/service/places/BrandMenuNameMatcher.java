package com.example.myserver.service.places;

import com.example.myserver.service.places.ReviewedMenuCatalogDocument.BrandMenuScope;
import java.text.Normalizer;
import java.util.Locale;

/** Local, literal, anchored brand matching. Never fuzzy-matches or sends restaurant names to AI. */
final class BrandMenuNameMatcher {
    private BrandMenuNameMatcher() {}

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replace('\u2019', '\'').replace('\u2018', '\'')
                .replace('\u02bc', '\'').strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static boolean validAlias(String value) {
        if (value == null || value.length() > 100 || value.chars().anyMatch(Character::isISOControl)) return false;
        String normalized = normalize(value);
        return normalized.length() >= 2 && normalized.length() <= 80
                && normalized.codePoints().filter(Character::isLetterOrDigit).count() >= 2;
    }

    static boolean matches(BrandMenuScope scope, String restaurantName) {
        if (restaurantName == null || restaurantName.length() > 300 || restaurantName.chars().anyMatch(Character::isISOControl)) return false;
        String name = normalize(restaurantName);
        if (name.isEmpty() || scope.excludedNamePrefixes().stream().map(BrandMenuNameMatcher::normalize).anyMatch(name::startsWith)) return false;
        return scope.nameAliases().stream().map(BrandMenuNameMatcher::normalize).anyMatch(alias -> {
            if (!name.startsWith(alias)) return false;
            if (name.length() == alias.length()) return true;
            char next = name.charAt(alias.length());
            return Character.isWhitespace(next) || "([-_·/".indexOf(next) >= 0;
        });
    }
}
