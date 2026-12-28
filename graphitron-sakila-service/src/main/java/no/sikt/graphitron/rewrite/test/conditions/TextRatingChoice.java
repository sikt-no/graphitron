package no.sikt.graphitron.rewrite.test.conditions;

/**
 * A record an input field's {@code @condition} takes a list of, one per {@code TextRatingChoiceInput}
 * element; its {@code rating} receives the {@code TextRating} value as the database string its
 * {@code @field(name:)} maps it to. See {@link InputFieldConditionFixtures#textRatingChoices}.
 */
public record TextRatingChoice(String rating) {}
