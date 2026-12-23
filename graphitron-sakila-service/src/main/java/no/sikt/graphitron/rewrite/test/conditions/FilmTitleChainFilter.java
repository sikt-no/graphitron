package no.sikt.graphitron.rewrite.test.conditions;

/**
 * A setter bean whose nested member is its own class: built from an outer input type and, one level
 * down, from a different inner input type, so the class recurs along a chain of input types that
 * does not; see {@link BeanConditionFixtures#filmTitleChain}.
 */
public class FilmTitleChainFilter {
    private String titlePrefix;
    private FilmTitleChainFilter inner;

    public String getTitlePrefix() { return titlePrefix; }
    public void setTitlePrefix(String titlePrefix) { this.titlePrefix = titlePrefix; }
    public FilmTitleChainFilter getInner() { return inner; }
    public void setInner(FilmTitleChainFilter inner) { this.inner = inner; }
}
