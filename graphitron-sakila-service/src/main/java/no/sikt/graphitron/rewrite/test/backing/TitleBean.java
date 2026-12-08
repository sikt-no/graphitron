package no.sikt.graphitron.rewrite.test.backing;

/** A bean whose members are its getters, there being no component to read: what backs a type read off a POJO. */
public class TitleBean {
    private Integer filmId;
    private String title;

    public TitleBean() {}

    public Integer getFilmId() {
        return filmId;
    }

    public void setFilmId(Integer filmId) {
        this.filmId = filmId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }
}
