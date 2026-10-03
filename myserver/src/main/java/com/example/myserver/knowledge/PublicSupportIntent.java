package com.example.myserver.knowledge;

import java.util.Set;

/** Reviewed public concepts only. Never construct an embedding phrase from user substrings. */
public enum PublicSupportIntent {
    GENERAL_ACTIVITY("General adult physical activity guidance.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Key Guidelines for Adults", "Chapter 4 / Aerobic Activity"),
    WEEKLY_AEROBIC_RECOMMENDATION("General adult weekly aerobic physical activity duration.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Key Guidelines for Adults", "Chapter 4 / Aerobic Activity", "Chapter 4 / How Many Days a Week and for How Long"),
    ACTIVITY_INTENSITY("Moderate and vigorous intensity physical activity for general adults.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Key Guidelines for Adults", "Chapter 4 / Aerobic Activity", "Chapter 4 / Talk Test"),
    SEDENTARY_REDUCTION("Reducing sedentary time and replacing sitting with physical activity.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Key Guidelines for Adults", "Chapter 4 / Active Adults"),
    GRADUAL_ACTIVITY_START("Starting with small amounts of activity for inactive adults. Starting walking gradually and increasing activity over time.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Gradual Walking", "Chapter 4 / Inactive or Insufficiently Active Adults", "Chapter 4 / Walking"),
    TALK_TEST("The talk test for judging physical activity intensity.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Talk Test"),
    MUSCLE_STRENGTHENING("Muscle strengthening of major muscle groups for general adults.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Muscle-Strengthening Activity", "Chapter 4 / Key Guidelines for Adults"),
    GRADUAL_MUSCLE_STRENGTHENING("Gradually increasing muscle strengthening activity for inactive adults.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Gradual Muscle Strengthening", "Chapter 4 / Muscle-Strengthening Activity"),
    FLEXIBILITY("Flexibility and stretching alongside aerobic and strengthening activity.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Flexibility Activities"),
    WARMUP_COOLDOWN("Warming up and cooling down during physical activity.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Warm-Up and Cool-Down"),
    ACTIVE_ADULT_PROGRESSION("Increasing physical activity for already active adults who meet the basic guidelines.", KnowledgeCategory.PHYSICAL_ACTIVITY,
            "Chapter 4 / Active Adults", "Chapter 4 / Key Guidelines for Adults"),
    WEIGHT_MANAGEMENT("General weight management principles through physical activity and balanced eating.", null,
            "Chapter 4 / Maintaining a Healthy Body Weight", "Healthy diet / How can the Eatwell Guide help", "Healthy diet / How does it work"),
    BALANCED_DIET("A balanced varied diet and proportions of the main food groups.", KnowledgeCategory.NUTRITION,
            "Healthy diet / How can the Eatwell Guide help", "Healthy diet / How does it work"),
    FRUIT_VEGETABLES("Fruit and vegetables as part of a varied balanced diet.", KnowledgeCategory.NUTRITION,
            "Food groups / Fruit and vegetables"),
    STARCHY_CARBOHYDRATES("Choosing wholegrain and higher fibre starchy foods.", KnowledgeCategory.NUTRITION,
            "Food groups / Starchy carbohydrates"),
    DAIRY_ALTERNATIVES("Dairy foods and unsweetened fortified alternatives in a balanced diet.", KnowledgeCategory.NUTRITION,
            "Food groups / Dairy and alternatives"),
    PROTEIN_FOODS("Beans pulses and other protein foods within a balanced diet.", KnowledgeCategory.NUTRITION,
            "Food groups / Protein and legumes"),
    FOOD_LABELS("Using food labels to compare products and make balanced food choices.", KnowledgeCategory.NUTRITION,
            "Food labelling"),
    OILS_FATS("Choosing unsaturated oils in small amounts within a balanced diet.", KnowledgeCategory.NUTRITION,
            "Healthy diet / How does it work", "Food labelling"),
    SUGAR("Limiting foods and drinks high in added sugars within a balanced diet.", KnowledgeCategory.NUTRITION,
            "Healthy diet / How does it work", "Food labelling"),
    SALT("Comparing salt content on food labels within a balanced diet.", KnowledgeCategory.NUTRITION,
            "Food labelling"),
    HYDRATION("General adult hydration and drink choices within a balanced diet.", KnowledgeCategory.NUTRITION,
            "Healthy diet / How can the Eatwell Guide help"),
    UNSUPPORTED_SWIMMING_COMPLETION_STANDARD("Official general adult swimming distance completion time requirements.", KnowledgeCategory.PHYSICAL_ACTIVITY);

    private final String publicConcept;
    private final KnowledgeCategory category;
    private final Set<String> sectionPaths;

    PublicSupportIntent(String publicConcept, KnowledgeCategory category, String... sectionPaths) {
        this.publicConcept = publicConcept;
        this.category = category;
        this.sectionPaths = Set.of(sectionPaths);
    }

    public String publicConcept() { return publicConcept; }
    public KnowledgeCategory category() { return category; }

    /** Topic compatibility only, NOT proof that the actual text supports a claim or number. */
    public boolean supportsSection(String sourceId, String sectionPath) {
        if (sourceId == null || sectionPath == null || !sectionPaths.contains(sectionPath)) return false;
        return sectionPath.startsWith("Chapter 4 / ")
                ? sourceId.equals("US_HHS_PHYSICAL_ACTIVITY") : sourceId.equals("UK_EATWELL_GUIDE");
    }
}
