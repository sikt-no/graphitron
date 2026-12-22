package no.sikt.graphitron.rewrite.model;

/**
 * One value of a {@link GraphitronType.EnumType}: its name, and the string it is bound by at run
 * time, which its {@code @field(name:)} writes and which is its name where none is written.
 * {@link no.sikt.graphitron.rewrite.EnumMappingResolver} matches the second against a column's or
 * parameter's Java enum constants. The schema emitter reads neither: it takes the value from the
 * emitted schema and the runtime name from the store.
 */
public record EnumValueSpec(String sdlName, String runtimeValue) {}
