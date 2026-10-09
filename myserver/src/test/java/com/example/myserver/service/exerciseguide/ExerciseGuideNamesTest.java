package com.example.myserver.service.exerciseguide;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExerciseGuideNamesTest {
    @Test void preservesOrderAndBoundsQueries() {
        assertThat(ExerciseGuideNames.mentioned("플랭크 30초. 스쿼트 10회. 런지 8회. 팔굽혀펴기 5회."))
                .extracting(ExerciseGuideNames.Name::query).containsExactly("플랭크", "스쿼트", "런지");
    }

    @Test void deduplicatesAliasesAndDoesNotSendPersonalText() {
        assertThat(ExerciseGuideNames.mentioned("체중 75kg, 스쿼트는 10회. 스쿼트를 2세트 하세요. 푸시업 5회."))
                .extracting(ExerciseGuideNames.Name::query).containsExactly("스쿼트", "팔굽혀펴기");
    }

    @Test void normalizesSpacedNamesButRequiresExactProviderMovement() {
        var name = ExerciseGuideNames.mentioned("팔 굽혀 펴기 5회").get(0);
        assertThat(name.matches("푸시업")).isTrue();
        assertThat(name.matches("팔 굽혀 펴기")).isTrue();
        assertThat(name.matches("벽 팔굽혀펴기")).isFalse();
        assertThat(name.matches("무릎 푸시업")).isFalse();
        assertThat(name.matches(null)).isFalse();
    }

    @Test void doesNotAttachReferenceToWarningOrUnrelatedSentence() {
        assertThat(ExerciseGuideNames.mentioned("오늘은 스쿼트를 하지 마세요.\n걷기 10분은 편한 속도로 해보세요."))
                .extracting(ExerciseGuideNames.Name::query).containsExactly("걷기");
        assertThat(ExerciseGuideNames.mentioned("Avoid squats.\nPlank 20 seconds."))
                .extracting(ExerciseGuideNames.Name::query).containsExactly("플랭크");
        assertThat(ExerciseGuideNames.mentioned("무릎이 아프면 런지를 피하세요." )).isEmpty();
    }

    @Test void doesNotMatchNameEmbeddedInDifferentWord() {
        assertThat(ExerciseGuideNames.mentioned("점프스쿼트, 플랭크잭, 런지점프" )).isEmpty();
        assertThat(ExerciseGuideNames.mentioned("식사에는 단백질을 함께 드세요." )).isEmpty();
        assertThat(ExerciseGuideNames.mentioned(null)).isEmpty();
    }

    @Test void canFindLaterAllowedMovementAfterEarlierNegation() {
        assertThat(ExerciseGuideNames.mentioned("스쿼트는 피하세요.\n통증이 없다면 스쿼트 5회부터."))
                .extracting(ExerciseGuideNames.Name::query).containsExactly("스쿼트");
    }

    @Test void doesNotSubstituteOrdinaryFormForVariantTechnique() {
        for (String variant : java.util.List.of("점프 스쿼트 10회", "jump squat 10 reps",
                "무릎 팔굽혀펴기 5회", "벽에 대고 팔굽혀펴기 5회", "무릎을 대고 푸시업 5회",
                "스쿼트 점프 8회", "스쿼트(점프) 8회", "사이드 플랭크 30초")) {
            assertThat(ExerciseGuideNames.mentioned(variant)).as(variant).isEmpty();
        }
    }
}
