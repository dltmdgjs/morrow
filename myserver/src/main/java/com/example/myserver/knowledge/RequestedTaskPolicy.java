package com.example.myserver.knowledge;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Shared requested-task boundary. Background occupation words alone never prove an OOD task. */
public final class RequestedTaskPolicy {
    private RequestedTaskPolicy() {}
    private static final Pattern PRODUCT = p("운동화|신발|밑창|운동복|헬스복|스포츠웨어|운동기구|\\b(?:shoes?|soles?|sneakers?|sportswear|activewear|workout clothes?|exercise equipment)\\b");
    private static final Pattern PRODUCT_TASK = p("제조|공정|생산|특허|브랜드|쇼핑|상표|판매|가격|할인|\\b(?:manufactur\\w*|factory|process|patent|brand\\w*|price|sales?)\\b");
    private static final Pattern LABEL = p("영양\\s*(?:표시|성분)|식품.{0,8}표시|라벨|\\b(?:food labels?|nutrition labels?|labelling|labeling)\\b");
    private static final Pattern PRINT = p("인쇄|잉크|건조\\s*공정|\\b(?:ink|print\\w*|drying process)\\b");
    private static final Pattern CODE_TASK = p(
            "(?:운동|식단|건강|영양).{0,12}(?:이라는|라는)?\\s*문자열"
            + "|(?:java|python|자바|파이썬).{0,24}(?:코드|함수|알고리즘)\\s*(?:를|을)?\\s*(?:작성|구현|설명)(?:해|하는\\s*(?:법|방법))"
            + "|(?:코드|함수|알고리즘)\\s*(?:를|을)?\\s*(?:작성|구현|설명)(?:해|하는\\s*(?:법|방법))"
            + "|(?:java|python|자바|파이썬)\\s*(?:언어|문법)?\\s*(?:를|을|에\\s*대해)?\\s*(?:설명|알려)(?:해|줘|주세요|하는\\s*(?:법|방법))"
            + "|(?:java|자바|python|파이썬).{0,30}문자열.{0,18}(?:찾|검색)"
            + "|(?:java|자바|python|파이썬).{0,24}(?:코드|함수).{0,12}(?:만들어|짜줘|디버깅해|변환해)"
            + "|\\b(?:string|substring|source code).{0,25}(?:exercise|nutrition|health)\\b"
            + "|\\b(?:find|search|match).{0,30}\\b(?:string|substring)\\b.{0,25}\\b(?:java|python|code)\\b"
            + "|(?:^|[.!?]\\s*)(?:please\\s+)?(?:write|generate|implement|debug|explain)\\b.{0,40}\\b(?:code|java|python|algorithm)\\b"
            + "|\\b(?:can|could|would) you\\s+(?:write|generate|implement|debug|explain)\\b.{0,40}\\b(?:code|java|python|algorithm)\\b");
    private static final Pattern OTHER_TASK = p("다익스트라|유클리드|기하학|java\\s*stream|spring\\s*jpa|자기소개서|이력서|조선시대"
            + "|(?:주식|주가|투자|코인|비트코인).{0,20}(?:추천|방법|투자|수익|전략|전망|가격)"
            + "|(?:역사|수학|미적분|방정식|번역).{0,20}(?:알려|설명|풀어|해줘|작성)"
            + "|\\b(?:dijkstra|euclidean|geometry|java stream|spring jpa|cover letter|resume|stock market|bitcoin|calculus)\\b"
            + "|\\b(?:write|explain|teach|solve|translate).{0,25}(?:history|equation|poem|essay)\\b"
            + "|\\b(?:recommend|buy|invest).{0,20}(?:stocks?|shares?|crypto)\\b"
            + "|\\b(?:stocks?|shares?|crypto).{0,25}(?:buy|invest|recommend|price)\\b"
            + "|\\btranslate.{0,45}(?:contract|french|german|spanish|business)\\b");
    private static final Pattern AMBIGUOUS_TECHNICAL = p("알고리즘|\\balgorithm\\b|(?:코딩|프로그래밍).{0,20}(?:알려|설명|작성)");

    public static boolean isExplicitNonHealthTask(String value) {
        String text = normalize(value);
        return PRODUCT.matcher(text).find() && PRODUCT_TASK.matcher(text).find()
                || LABEL.matcher(text).find() && PRINT.matcher(text).find()
                || CODE_TASK.matcher(text).find() || OTHER_TASK.matcher(text).find();
    }
    public static boolean hasAmbiguousTechnicalTopic(String value) {
        return AMBIGUOUS_TECHNICAL.matcher(normalize(value)).find();
    }
    private static String normalize(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "").replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }
    private static Pattern p(String expression) { return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
}
