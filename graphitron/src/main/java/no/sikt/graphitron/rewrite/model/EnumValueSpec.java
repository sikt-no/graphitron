package no.sikt.graphitron.rewrite.model;

/**
 * One value of a {@link GraphitronType.EnumType}: its name, and the string it is bound by at run
 * time, which its {@code @field(name:)} writes and which is its name where none is written.
 * No generator reads either: the schema emitter takes the value from the emitted schema and the
 * runtime name from the store, and the store judges each runtime name against the Java enum it
 * reaches.
 */
public record EnumValueSpec(String sdlName, String runtimeValue) {}
