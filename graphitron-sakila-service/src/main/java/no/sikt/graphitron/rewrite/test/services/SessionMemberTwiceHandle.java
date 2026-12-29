package no.sikt.graphitron.rewrite.test.services;

/**
 * A session handle offering one member twice: {@code getActive} and {@code isActive} both spell the
 * property {@code active}, so {@code $session.active} names no single accessor. Never constructed.
 */
public final class SessionMemberTwiceHandle {

    private SessionMemberTwiceHandle() {}

    public String getActive() {
        return null;
    }

    public boolean isActive() {
        return false;
    }

    public String getLabel() {
        return null;
    }
}
