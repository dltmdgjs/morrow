package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Request-local choice data only: never instructions, a global keyword whitelist or classifier input. */
final class AssistantChoiceContinuation {
    private static final FastChatScopeGuard SAFETY = new FastChatScopeGuard();
    private static final String ONE = "[\\p{L}\\p{N}][\\p{L}\\p{N}().+_ -]{0,31}";
    private static final String INVITATION = "\\s*중(?:에서)?\\s*(?:하나|한\\s*가지|어느|어떤|선택)";
    private static final Pattern QUOTED = Pattern.compile("[\"“‘'`]([^\"”’'`\\n]{1,180})[\"”’'`]" + INVITATION);
    // Anchor the entire unquoted list: never salvage a suffix of a multiword or oversized list.
    private static final Pattern SIMPLE = Pattern.compile("(?:^|\\n|[:：])\\s*(" + ONE + "(?:\\s*[/|,]\\s*" + ONE + "){1,5})" + INVITATION);
    private static final Pattern INDEX = Pattern.compile("^(?:그럼\\s*|그러면\\s*)?([1-6])\\s*번(?:으로|이요|요)?(?:\\s*(?:해줘|해주세요|할게요|할게))?[.!?~]*$");
    private static final String SUFFIX = "(?:으로|로|이요|요|을|를)?(?:\\s*(?:해줘|해주세요|추천해줘|추천해주세요|부탁해요|할게요|할게))?[.!?~]*";

    private AssistantChoiceContinuation() { }

    /** Only the assistant immediately before this user turn is eligible, within the supplied room history. */
    static List<UserTurn> userTurns(List<ChatMessageContext> history) {
        List<UserTurn> users = new ArrayList<>();
        String assistant = null;
        if (history != null) for (var turn : history) {
            if (turn == null) { assistant = null; continue; }
            if (turn.role() == ChatMessageRole.USER) {
                users.add(new UserTurn(turn.content() == null ? "" : turn.content(), assistant));
                assistant = null;
            } else if (turn.role() == ChatMessageRole.ASSISTANT && !users.isEmpty()) {
                assistant = turn.content();
            }
        }
        return users;
    }

    static boolean matches(String reply, String assistant) {
        if (reply == null || reply.isBlank() || reply.length() > 160
                || assistant == null || assistant.length() > 2_000) return false;
        // A stored answer is untrusted data too; an explicit topic switch/medical turn cannot offer authority.
        if (blocked(SAFETY.classify(reply).scope()) || blocked(SAFETY.classify(assistant).scope())) return false;
        String query = normalize(reply), prompt = normalize(assistant).replaceAll(" *\\n *", "\n");
        for (Pattern list : List.of(QUOTED, SIMPLE)) {
            var matcher = list.matcher(prompt);
            while (matcher.find()) {
                if (list == SIMPLE && followsSeparator(prompt, matcher.start())) continue;
                String[] options = Arrays.stream(matcher.group(1).split("\\s*[/|,]\\s*", -1))
                        .map(String::strip).toArray(String[]::new);
                if (options.length < 2 || options.length > 6) continue;
                if (Arrays.stream(options).anyMatch(name -> name.isEmpty() || name.length() > 32)
                        || Arrays.stream(options).distinct().count() != options.length) continue;
                var index = INDEX.matcher(query);
                if (index.matches() && Integer.parseInt(index.group(1)) <= options.length) return true;
                for (String option : options) {
                    if (query.matches("^(?:그럼\\s*|그러면\\s*)?" + Pattern.quote(option) + SUFFIX + "$")) return true;
                }
            }
        }
        return false;
    }

    private static boolean blocked(ChatScope scope) {
        return scope == ChatScope.OUT_OF_SCOPE || scope == ChatScope.MEDICAL_HIGH_RISK;
    }
    private static boolean followsSeparator(String prompt, int start) {
        int before = start - 1;
        while (before >= 0 && Character.isWhitespace(prompt.charAt(before))) before--;
        return before >= 0 && "/|,".indexOf(prompt.charAt(before)) >= 0;
    }
    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "")
                .strip().replaceAll("[\\p{Zs}\\t\\r]+", " ").toLowerCase(Locale.ROOT);
    }
    record UserTurn(String content, String previousAssistant) { }
}
