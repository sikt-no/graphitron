package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.model.GraphitronType;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The resolved {@link no.sikt.graphitron.model.jooq.ColumnRef} a discriminated interface's verdict
 * carries, which the typed comparison bind reads its data type off.
 *
 * <p>An unresolvable {@code @discriminate(on:)} is the store's DISCRIMINATE_UNKNOWN_COLUMN and a
 * {@code @discriminator(value:)} outside an enum column's literals its DISCRIMINATOR_NOT_IN_DOMAIN,
 * both pinned by {@code defects/discriminator.graphqls}; these cases pin that valid literals, a
 * dashed database literal and an open varchar domain, classify.
 */
@PipelineTier
class DiscriminatorColumnGuardPipelineTest {

    // ===== the resolved column the verdict carries =====

    @Test
    void enumDiscriminatedInterface_carriesTheResolvedColumnWithItsEnumClass() {
        // film.rating is Postgres mpaa_rating, the reproduction shape this coverage exists for.
        var schema = build("""
            interface FilmKind @table(name: "film") @discriminate(on: "rating") {
                filmId: Int!    @field(name: "film_id")
                title:  String! @field(name: "title")
            }
            type GFilm implements FilmKind @table(name: "film") @discriminator(value: "G") {
                filmId: Int!    @field(name: "film_id")
                title:  String! @field(name: "title")
            }
            type Query { filmKinds: [FilmKind!]! }
            """);

        var iface = (GraphitronType.TableInterfaceType) schema.type("FilmKind");
        var column = iface.discriminatorColumn();
        assertThat(column.sqlName()).isEqualTo("rating");
        assertThat(column.javaName())
            .as("the renderer spells <tableLocal>.<javaName>.getDataType() off this")
            .isEqualTo("RATING");
        assertThat(column.columnClass())
            .as("the enum class is carried end to end rather than collapsed to a bare SQL name; "
                + "it is what closes the value domain")
            .isEqualTo("no.sikt.graphitron.rewrite.test.jooq.public_.enums.MpaaRating");
    }

    @Test
    void enumDiscriminatedInterface_acceptsADashedDatabaseLiteral() {
        // 'PG-13' is a database literal that is not a Java identifier (the constant is PG_13).
        // @discriminator(value:) names the literal, so this classifies.
        var schema = build("""
            interface FilmKind @table(name: "film") @discriminate(on: "rating") {
                filmId: Int! @field(name: "film_id")
            }
            type Pg13Film implements FilmKind @table(name: "film") @discriminator(value: "PG-13") {
                filmId: Int! @field(name: "film_id")
            }
            type Query { filmKinds: [FilmKind!]! }
            """);

        assertThat(schema.type("FilmKind")).isInstanceOf(GraphitronType.TableInterfaceType.class);
    }

    @Test
    void openValueDomain_keepsNoLiteralCheck() {
        // film.text_rating is varchar: nothing closes its domain, so any literal classifies. The
        // check is enum-ness, not a general value whitelist.
        var schema = build("""
            interface MediaItem @table(name: "film") @discriminate(on: "text_rating") {
                title: String
            }
            type Film implements MediaItem @table(name: "film") @discriminator(value: "anything at all") {
                title: String
            }
            type Query { media: [MediaItem!]! }
            """);

        assertThat(schema.type("MediaItem")).isInstanceOf(GraphitronType.TableInterfaceType.class);
    }

    private static GraphitronSchema build(String sdl) {
        return TestSchemaHelper.buildSchema(sdl);
    }
}
