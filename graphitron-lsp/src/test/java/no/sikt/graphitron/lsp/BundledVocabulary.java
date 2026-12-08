package no.sikt.graphitron.lsp;

import no.sikt.graphitron.lsp.parsing.LspVocabulary;
import no.sikt.graphitron.model.test.FactGraphs;

/**
 * The directive vocabulary graphitron ships, read off a fact document's graph.
 *
 * <p>For the tests whose subject is something else. A completion or diagnostics case needs a
 * vocabulary in order to have a coordinate at all, but what it is asserting is what happens at that
 * coordinate, and a store of its own per test class for the definitions every graph captures
 * identically would be scaffolding rather than fixture.
 *
 * <p>Capture parses graphitron's bundled {@code directives.graphqls} alongside every document, so
 * the vocabulary of a document that declares no directive of its own is the shipped one. The
 * document read is the smallest such scenario; any other would answer the same.
 *
 * <p><b>Only for a fixture that declares no directives of its own.</b> A vocabulary is one graph's,
 * and a surface handed this one alongside a handle on some other graph is being told the shipped
 * definitions are all there are. That is true of most fixtures and false of any that declares a
 * directive an author wrote, so those read their vocabulary off their own graph with
 * {@link LspVocabulary#load}. Production cannot get this wrong, both halves coming from the one
 * workspace.
 *
 * <p>Read once per JVM and kept: the vocabulary is plain data, holding nothing of the store it was
 * read from, and it does not change between tests.
 */
public final class BundledVocabulary {

    /** A document declaring no directive of its own. */
    private static final String DOCUMENT = "scenarios/outbox-configuration-none";

    private static LspVocabulary vocabulary;

    private BundledVocabulary() {}

    /** The shipped vocabulary, read through {@code facts} on first use. */
    public static synchronized LspVocabulary get(FactGraphs.Reader facts) {
        if (vocabulary == null) {
            vocabulary = facts.read(DOCUMENT, graph -> LspVocabulary.load(graph.handle()));
        }
        return vocabulary;
    }
}
