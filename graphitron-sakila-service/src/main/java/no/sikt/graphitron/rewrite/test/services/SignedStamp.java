package no.sikt.graphitron.rewrite.test.services;

/** A {@link Stamp} by two steps, its own header naming {@link DatedStamp} alone. */
public class SignedStamp extends DatedStamp {

    public SignedStamp(String text) {
        super(text);
    }
}
