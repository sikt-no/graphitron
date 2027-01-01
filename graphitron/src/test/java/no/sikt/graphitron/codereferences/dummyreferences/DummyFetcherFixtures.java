package no.sikt.graphitron.codereferences.dummyreferences;

/**
 * Backing fixtures for {@code FetcherPipelineTest}'s generic result-type emission tests, which
 * bind their result type through a {@code @service} producer (in {@link DummyService}) returning
 * one of these records. The component shapes match the test SDL field shapes so each inner
 * field is read by its component.
 */
public final class DummyFetcherFixtures {

    private DummyFetcherFixtures() {}

    /** Backs {@code type Container { value: String }}: a single String-accessor scalar field. */
    public record ContainerRecord(String value) {}

    /** Backs {@code type FilmStats { count: Int }}: a single Integer-accessor scalar field. */
    public record FilmStatsRecord(Integer count) {}

    /** Backs {@code type FilmDetails { stats: FilmStats }}: a nested-record component field. */
    public record FilmDetailsRecord(FilmStatsRecord stats) {}

    /**
     * Backs record-read accessor-name cases: exposes both a {@code title} accessor (SDL field name)
     * and a {@code film_title} accessor (the {@code @field(name: "film_title")} override target),
     * so the same backing serves the with- and without-override variants.
     */
    public record DetailsProps(String title, String film_title) {}

    /** Class-backed producer shape for the @pivot mixed-source reach: slots as record components. */
    public record TranslatedTextsDto(String nn, String nb) {}
}
