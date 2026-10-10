package com.example.myserver.service.exerciseguide;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Small conservative alias allowlist. A related movement is not the same technique. */
final class ExerciseGuideNames {
    private static final Pattern AVOID = Pattern.compile(
            "(?:하지\\s*마|하지\\s*않|하지\\s*말|피하|피해|금지|제외|권하지|추천하지|안\\s*하|not\\s+recommended|avoid|don't)",
            Pattern.CASE_INSENSITIVE);
    private static final String VARIANT = "(?:점프|점핑|와이드|불가리안|사이드|리버스|벽|무릎|덤벨|바벨|밴드|한\\s*발|싱글\\s*레그|잭|"
            + "jump(?:ing)?|wide|bulgarian|side|reverse|wall|knee|incline|decline|dumbbell|barbell|band|single[ -]?leg|jack)";
    private static final Pattern VARIANT_BEFORE = Pattern.compile(VARIANT
            + "(?:(?:을|를|에)?\\s*(?:대고|들고|짚고|기대어|사용한|활용한|하는))?[\\s*_–—-]*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VARIANT_AFTER = Pattern.compile("^[\\s*_(–—-]*" + VARIANT
            + "(?=$|[\\s\\d.,:;!?()*/·–—-]|[은는을를이가와과로])", Pattern.CASE_INSENSITIVE);
    private static final List<Name> NAMES = List.of(
            name("스쿼트", "스쿼트", "squat", "squats"),
            name("런지", "런지", "lunge", "lunges"),
            name("플랭크", "플랭크", "plank"),
            name("팔굽혀펴기", "팔굽혀펴기", "팔 굽혀 펴기", "푸시업", "푸쉬업", "push-up", "pushup", "push-ups"),
            name("걷기", "걷기", "걷는", "걸으", "walking"),
            name("달리기", "달리기", "러닝", "런닝", "조깅", "running", "jogging"),
            name("윗몸일으키기", "윗몸일으키기", "윗몸 일으키기", "sit-up", "sit-ups"),
            name("브리지", "브리지", "브릿지", "bridge"),
            name("팔벌려뛰기", "팔벌려뛰기", "팔 벌려 뛰기", "점핑잭", "jumping jack", "jumping jacks"),
            name("버피", "버피", "burpee", "burpees"),
            name("크런치", "크런치", "crunch", "crunches"),
            name("데드리프트", "데드리프트", "deadlift"));

    private ExerciseGuideNames() {}

    static List<Name> mentioned(String answer) {
        if (answer == null || answer.isBlank()) return List.of();
        String normalized = Normalizer.normalize(answer, Normalizer.Form.NFC);
        List<Found> found = new ArrayList<>();
        for (Name name : NAMES) {
            var matcher = name.mention.matcher(normalized);
            while (matcher.find()) {
                int start = Math.max(normalized.lastIndexOf('\n', matcher.start()),
                        normalized.lastIndexOf('.', matcher.start()));
                int newline = normalized.indexOf('\n', matcher.end());
                int period = normalized.indexOf('.', matcher.end());
                int end = normalized.length();
                if (newline >= 0) end = Math.min(end, newline);
                if (period >= 0) end = Math.min(end, period);
                String sentence = normalized.substring(Math.max(0, start), end);
                String before = normalized.substring(Math.max(0, start), matcher.start());
                String after = normalized.substring(matcher.end(), end);
                if (!AVOID.matcher(sentence).find() && !VARIANT_BEFORE.matcher(before).find()
                        && !VARIANT_AFTER.matcher(after).find()) {
                    found.add(new Found(name, matcher.start()));
                    break;
                }
            }
        }
        return found.stream().sorted(Comparator.comparingInt(Found::position))
                .map(Found::name).limit(3).toList();
    }

    private static Name name(String query, String... aliases) {
        String expression = String.join("|", java.util.Arrays.stream(aliases)
                .map(Pattern::quote).toList());
        Pattern mention = Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + expression
                + ")(?=$|[\\s\\d.,:;!?()\\[\\]*/·–—-]|[은는을를이가와과로])", Pattern.CASE_INSENSITIVE);
        return new Name(query, List.of(aliases), mention);
    }

    static String normalize(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC)
                .replaceAll("[\\s-]+", "").toLowerCase(Locale.ROOT);
    }

    record Name(String query, List<String> aliases, Pattern mention) {
        boolean matches(String providerName) {
            String value = normalize(providerName);
            return !value.isEmpty() && aliases.stream().anyMatch(alias -> normalize(alias).equals(value));
        }
    }
    private record Found(Name name, int position) {}
}
