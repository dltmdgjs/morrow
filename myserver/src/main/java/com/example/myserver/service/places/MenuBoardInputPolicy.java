package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuBoardComparisonRequest;
import com.example.myserver.exception.ApiException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** Conservative text checks, not a proof of menu authenticity or a complete personal-data detector. */
final class MenuBoardInputPolicy {
    private static final Pattern MENU_CHARACTERS = Pattern.compile("[\\p{L}\\p{N}\\p{M}\\p{Zs}.,'’()/\\[\\]&+%|·ㆍ-]+");
    private static final Pattern WEB = Pattern.compile("(?i)(?:https?://|www\\.|(?:[a-z0-9-]+\\.)+[a-z]{2,63}(?:\\b|/))");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s().|-]{6,}\\d");
    private static final Pattern ADDRESS = Pattern.compile("(?:[가-힣]{2,}(?:로|길)\\s*\\d+(?:-\\d+)?|[가-힣]+(?:동|읍|면|리)\\s*\\d+-\\d+)");
    private static final Pattern COORDINATES = Pattern.compile("[-+]?\\d{1,3}\\.\\d{2,}\\s*,\\s*[-+]?\\d{1,3}\\.\\d{2,}");

    private MenuBoardInputPolicy() {}
    static List<String> names(MenuBoardComparisonRequest request) {
        if (request == null || !Boolean.TRUE.equals(request.confirmed()) || request.consentVersion() == null
                || request.consentVersion() != 1 || request.menuNames() == null
                || request.menuNames().isEmpty() || request.menuNames().size() > 20) invalid();
        List<String> result = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        for (String raw : request.menuNames()) {
            if (raw == null || raw.length() > 80 || raw.codePoints().anyMatch(MenuBoardInputPolicy::nonText)) invalid();
            String name = Normalizer.normalize(raw, Normalizer.Form.NFKC).strip();
            if (name.isBlank() || name.length() > 80 || !MENU_CHARACTERS.matcher(name).matches() || name.indexOf('@') >= 0
                    || WEB.matcher(name).find() || ADDRESS.matcher(name).find() || COORDINATES.matcher(name).find()) invalid();
            name = name.replaceAll("\\p{Zs}+", " ");
            if (!unique.add(name.toLowerCase(Locale.ROOT))) invalid();
            var phones = PHONE.matcher(name);
            while (phones.find()) {
                if (phones.group().chars().filter(Character::isDigit).count() >= 8) invalid();
            }
            result.add(name);
        }
        return List.copyOf(result);
    }
    private static boolean nonText(int codePoint) {
        return Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.FORMAT
                || Character.getType(codePoint) == Character.SURROGATE;
    }
    private static void invalid() {
        // Never include a rejected menu, potential identifier, URL or a matching regular expression.
        throw new ApiException(HttpStatus.BAD_REQUEST, "메뉴명만 1개에서 20개까지 입력하고 확인과 비교 동의를 완료해 주세요.");
    }
}
