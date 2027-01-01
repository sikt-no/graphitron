package no.sikt.graphitron.rewrite.test.services;

/** A text a scalar coerces, which {@link DatedStamp} and, below that, {@link SignedStamp} are. */
public class Stamp {

    private final String text;

    public Stamp(String text) {
        this.text = text;
    }

    @Override
    public String toString() {
        return text;
    }
}
