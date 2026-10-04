package com.daniel.health.morrow.remote;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** Shared UI/transport validation of reviewed menu names; never extracts or guesses menu facts. */
public final class MenuBoardSubmission {
    public static final int MAX_NAMES = 20;
    public static final int MAX_NAME_LENGTH = 80;
    // Keep these bounds/patterns in step with the server's MenuBoardInputPolicy.
    private static final Pattern MENU_CHARACTERS = Pattern.compile("[\\p{L}\\p{N}\\p{M}\\p{Zs}.,'’()/\\[\\]&+%|·ㆍ-]+");
    private static final Pattern WEB = Pattern.compile("(?i)(?:https?://|www\\.|(?:[a-z0-9-]+\\.)+[a-z]{2,63}(?:\\b|/))");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s().|\u002d]{6,}\\d");
    private static final Pattern ADDRESS = Pattern.compile("(?:[가-힣]{2,}(?:로|길)\\s*\\d+(?:-\\d+)?|[가-힣]+(?:동|읍|면|리)\\s*\\d+-\\d+)");
    private static final Pattern COORDINATES = Pattern.compile("[-+]?\\d{1,3}\\.\\d{2,}\\s*,\\s*[-+]?\\d{1,3}\\.\\d{2,}");

    private MenuBoardSubmission() { }

    /** Empty editor lines are ignored; each remaining line must be one user-confirmed menu. */
    public static List<String> validatedNames(String multiline) {
        if (multiline == null || multiline.length() > 5000) throw invalid();
        List<String> names = new ArrayList<>();
        for (String line : multiline.split("\\r?\\n", -1)) if (!line.trim().isEmpty()) names.add(line);
        return validatedNames(names);
    }

    /** Keeps submitted order and indices; duplicate or unsafe rows are rejected, not silently removed. */
    public static List<String> validatedNames(List<String> names) {
        if (names == null || names.isEmpty() || names.size() > MAX_NAMES) throw invalid();
        List<String> normalized = new ArrayList<>();
        Set<String> unique = new LinkedHashSet<>();
        for (String supplied : names) {
            if (supplied == null || supplied.length() > MAX_NAME_LENGTH || supplied.codePoints().anyMatch(MenuBoardSubmission::unsafeCharacter)) throw invalid();
            String name = stripWhitespace(Normalizer.normalize(supplied, Normalizer.Form.NFKC));
            if (name.isEmpty() || name.length() > MAX_NAME_LENGTH || !MENU_CHARACTERS.matcher(name).matches()
                    || name.indexOf('@') >= 0 || WEB.matcher(name).find() || ADDRESS.matcher(name).find()
                    || COORDINATES.matcher(name).find()) throw invalid();
            name = name.replaceAll("\\p{Zs}+", " ");
            // These are recognizable-format filters, not a guarantee that all personal data is detected.
            if (!unique.add(name.toLowerCase(Locale.ROOT))) throw invalid();
            java.util.regex.Matcher phones = PHONE.matcher(name);
            while (phones.find()) if (phones.group().chars().filter(Character::isDigit).count() >= 8) throw invalid();
            normalized.add(name);
        }
        return Collections.unmodifiableList(normalized);
    }

    private static boolean unsafeCharacter(int value) {
        int type = Character.getType(value);
        return Character.isISOControl(value) || type == Character.FORMAT || type == Character.SURROGATE;
    }
    /** Equivalent to String.strip(), without requiring that newer platform method on Android 26. */
    private static String stripWhitespace(String value) {
        int start = 0, end = value.length();
        while (start < end && Character.isWhitespace(value.codePointAt(start))) start += Character.charCount(value.codePointAt(start));
        while (start < end && Character.isWhitespace(value.codePointBefore(end))) end -= Character.charCount(value.codePointBefore(end));
        return value.substring(start, end);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("메뉴명만 1~20개 입력하고 내용을 다시 확인해 주세요."); }
}
