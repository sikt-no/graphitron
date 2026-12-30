package no.sikt.graphitron.rewrite.test.services;

/** Hands over {@link MemberShapes}, whose members the facts read and nothing calls. */
public final class MemberShapesService {

    private MemberShapesService() {}

    /** Never called. */
    public static MemberShapes shapes() {
        return null;
    }
}
