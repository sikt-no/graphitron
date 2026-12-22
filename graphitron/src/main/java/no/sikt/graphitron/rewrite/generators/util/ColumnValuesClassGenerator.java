package no.sikt.graphitron.rewrite.generators.util;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;

import javax.lang.model.element.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Generates the {@code ColumnValues} utility class, emitted once per code-generation run: the one
 * decode-side answer to "is this value a value of that column, and if so which one".
 *
 * <p>Every entry point runs the value on the <em>column trip</em>, read off the column's
 * {@code DataType} and its converter (jOOQ's identity converter when the column has none, so there
 * is one emitted shape): the user value {@code type.convert(input)}, or the input parsed as the
 * parse class {@code exact} is handed for a converter's user type, the database value
 * {@code converter.to(user)}, and the canonical value {@code converter.from(database)};
 * {@code fromDatabase} starts the trip at the database value. The trip
 * fails when a step gives {@code null} or throws {@code IllegalArgumentException} or
 * {@code DataTypeException}; any other exception is a fault in the consumer's converter and
 * propagates. Following the value through the converter is what catches a converter-backed column,
 * where {@code convert} alone passes a user-type input through untouched and the value would only
 * fail at bind time.
 *
 * <ul>
 *   <li>{@code exact(type, text)} is the inverse of {@code NodeIdEncoder.encode}, for
 *       server-minted text: the trip succeeds, the canonical value's {@code toString()} is the
 *       text, and the value fits the column's declared precision. It refuses a wrapped number, a
 *       padded or reformatted one, and any text the encoder never writes. On a converted column
 *       whose user type jOOQ has a text form for, the trip's first step parses the text as that
 *       type rather than through {@code convert}, which on a converted type parses as the database
 *       type and can drop what the user type's text carries: the time of day of a date-only
 *       database type bound to {@code LocalDateTime}. Any other converted column parses as the
 *       database type, the converter's {@code from} giving the value.</li>
 *   <li>{@code coerce(type, value)} is the documented wire coercion for authored values (a tenant
 *       argument, a federation {@code @key} field): the trip succeeds, a value that reads as a
 *       number lands on that number or its integral part (so {@code "1.5"} binds as {@code 1} on an
 *       integer column but a number that wraps is refused), and the value fits the declared
 *       precision.</li>
 *   <li>{@code folded(type, text)} names what {@code exact} cannot: for a slot over a
 *       converter's user type, the value the trip came back as when the converter did not give the
 *       parsed value back ({@code from(to(parsed))} is not {@code parsed}), else {@code null}. It
 *       compares values, not text, so a padded or reformatted number is no fold, and it answers
 *       {@code null} without a parse class, since a consumer's own class need not have value
 *       equality. The node-id decode asks it only after {@code exact} refused a slot, to tell an
 *       operator that a key column's converter loses what the column holds.</li>
 *   <li>{@code fromDatabase(type, value)} reads a value written as the column's <em>database</em>
 *       value, as a connection cursor carries it: the trip's first step parses the input as the
 *       database type ({@code type.getSQLDataType().convert(input)}) and the canonical value is
 *       {@code converter.from} of that, which must fit the declared precision. Parsing through the
 *       converted {@code convert} instead would answer {@code null} for text the user type does not
 *       share with the database type, and hand an input that is already an instance of the user
 *       type back untouched rather than converting it. A date column whose database class is
 *       {@code java.sql.Date}, the one date class that can hold a time of day, reads the input as a
 *       date-time and coerces that to the column, so the time {@code toText} wrote survives; the
 *       plain date parse would bind midnight. Input that does not read as a date-time (one carrying
 *       an offset) falls back to the plain parse, so nothing read before is refused. It is asked
 *       only of a column {@code writtenByDatabase} answers {@code false} for, which has a SQL
 *       type.</li>
 *   <li>{@code fromWire(type, value)} is the column's own coercion of a client's wire value, the
 *       one a column-bound {@code ID} argument or input field binds through: jOOQ's
 *       {@code DSL.val(value, type).getValue()}, so it answers what that answers (a number that
 *       does not parse is {@code null}), save that a value {@code inRange} refuses is
 *       {@code null} before jOOQ parses it. It runs no trip and refuses no wrap; it is the
 *       generated filters' coercion, bounded. A connection cursor of the release-candidate form
 *       reads its tokens through it too.</li>
 * </ul>
 *
 * <p>Each first asks the private {@code inRange(type, value)}, which bounds the work: on a column
 * with a number class on either side of its converter, text over {@code MAX_NUMBER_TEXT}
 * characters, or a number with more integer digits than that class holds or more than
 * {@code MAX_DIGITS} fraction digits, is no value of the column. It is decided from the text's
 * length and the number's scale and bit length before anything parses or rescales the value, since
 * parsing and rescaling cost time that grows with a value's length and exponent. The bound is a
 * precondition of the entry points rather than a check of its own, so a caller cannot read a value
 * at a column through this class without it, and code that reads one some other way is the thing
 * to change.
 *
 * <p>Each returns the canonical value or {@code null}; none throws for a value that is not a
 * value of the column, so whether that is a skipped slot or a client error stays with the caller.
 *
 * <p>{@code toText(type, value)} is the inverse of {@code fromDatabase}: the text a connection
 * cursor carries for a column's database value, in Oracle's {@code JSON_ARRAY} rendering, which is
 * what Graphitron 9 issued there. The column's SQL type decides the form, and the value is first
 * coerced to one canonical class for that type, so the form never depends on the value's Java
 * class: a number bare with no trailing fractional zeros, a boolean bare, a date as a date-time
 * with no fraction, a timestamp with its fraction only when non-zero, a timestamp with time zone
 * with its fraction always and then its offset ({@code Z} at UTC), every fraction to six digits or
 * nine. Anything else, and any value the coercion refuses (a floating-point NaN or infinity, which
 * JSON cannot hold), is its {@code toString()} as a JSON string: the text of a character, uuid or
 * enum column, which is the database's own.
 *
 * <p>{@code literal(value)} is the value a column read answers as text: an
 * {@code org.jooq.EnumType}'s {@code getLiteral()}, the value the database stores, and any other
 * value unchanged, {@code null} included. A jOOQ-generated enum does not override
 * {@code toString()}, so without it a {@code String} or {@code ID} over a database enum column
 * would answer the constant's name ({@code PG_13}) where the column holds {@code PG-13}. It tests
 * the value rather than the column, so a read whose column is not known at generation calls it
 * too; asking jOOQ to convert instead would change the text of a {@code jsonb} or binary value.
 *
 * <p>{@code writtenByDatabase(type)} decides which party writes and reads a column's cursor
 * element, and it is the one place that is decided. Java does, through {@code toText} and
 * {@code fromDatabase}, for a column whose Java reading is exact: the forms Graphitron 9 issued
 * (numeric, boolean, date, timestamp, timestamp with time zone) and the types whose Java value and
 * text are the database's (character, uuid, enum). The database does for every other column, a
 * column with no SQL type among them: the page selects {@code cast(column as varchar)} and the
 * seek binds {@code cast(? as <the column's type>)}, so nothing Java cannot say (an
 * {@code infinity} bound, a fraction of a second, an array, a type with no Java class) is lost.
 * The default is the database, so a type nobody listed is carried exactly. It reads the column's
 * {@code DataType} at runtime rather than a fact fixed at generation, so a {@code method:} sort
 * key, an expression the generator never classified, is answered like a column.
 */
public class ColumnValuesClassGenerator {

    public static final String CLASS_NAME = "ColumnValues";

    private static final ClassName DATA_TYPE           = ClassName.get("org.jooq", "DataType");
    private static final ClassName ENUM_TYPE           = ClassName.get("org.jooq", "EnumType");
    private static final ClassName CONVERTER           = ClassName.get("org.jooq", "Converter");
    private static final ClassName DATA_TYPE_EXCEPTION = ClassName.get("org.jooq.exception", "DataTypeException");
    private static final ClassName DSL                 = ClassName.get("org.jooq.impl", "DSL");
    private static final ClassName BIG_DECIMAL         = ClassName.get(BigDecimal.class);
    private static final ClassName BIG_INTEGER         = ClassName.get(BigInteger.class);
    private static final ClassName ROUNDING_MODE       = ClassName.get(RoundingMode.class);
    private static final ClassName TRIP                = ClassName.get("", "Trip");
    private static final ClassName TEXT                = ClassName.get("", "Text");
    private static final ClassName SQL_DATA_TYPE       = ClassName.get("org.jooq.impl", "SQLDataType");
    private static final ClassName DATE_TIME_FORMATTER = ClassName.get("java.time.format", "DateTimeFormatter");
    private static final ClassName OFFSET_DATE_TIME    = ClassName.get("java.time", "OffsetDateTime");
    private static final ClassName LOCAL_DATE_TIME     = ClassName.get("java.time", "LocalDateTime");
    private static final ClassName INSTANT             = ClassName.get("java.time", "Instant");
    private static final ClassName ZONE_OFFSET         = ClassName.get("java.time", "ZoneOffset");
    private static final ClassName U_BYTE              = ClassName.get("org.jooq.types", "UByte");
    private static final ClassName U_SHORT             = ClassName.get("org.jooq.types", "UShort");
    private static final ClassName U_INTEGER           = ClassName.get("org.jooq.types", "UInteger");
    private static final ClassName U_LONG              = ClassName.get("org.jooq.types", "ULong");

    /** The name of the formatter for a date-time to whole seconds, the part every temporal form shares. */
    private static final String SECONDS = "SECONDS";

    public static List<TypeSpec> generate() {
        var t = TypeVariableName.get("T");
        var d = TypeVariableName.get("D");
        TypeName dataTypeOfT = ParameterizedTypeName.get(DATA_TYPE, t);
        TypeName dataTypeWildcard = ParameterizedTypeName.get(DATA_TYPE, WildcardTypeName.subtypeOf(ClassName.OBJECT));
        TypeName tripOfT = ParameterizedTypeName.get(TRIP, t);
        TypeName tripWildcard = ParameterizedTypeName.get(TRIP, WildcardTypeName.subtypeOf(ClassName.OBJECT));
        TypeName classWildcard = ParameterizedTypeName.get(ClassName.get(Class.class),
            WildcardTypeName.subtypeOf(ClassName.OBJECT));

        var exact = MethodSpec.methodBuilder("exact")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(dataTypeOfT, "type")
            .addParameter(String.class, "text")
            .addJavadoc("The value server-minted {@code text} names in a column of {@code type}, or {@code null}\n"
                + "when it names none: the text must be exactly what {@code NodeIdEncoder.encode} writes for\n"
                + "that value, and the value must fit the column. The text is parsed as {@code parseClass}\n"
                + "says before the converter runs on it.\n")
            .addStatement("if (text == null || !inRange(type, text)) return null")
            .addStatement("$T trip = trip(type, parseClass(type), text)", tripOfT)
            .addStatement("if (trip == null || !trip.canonical.toString().equals(text)) return null")
            .addStatement("return fitsPrecision(type, numericValue(trip)) ? trip.canonical : null")
            .build();

        var coerce = MethodSpec.methodBuilder("coerce")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(dataTypeOfT, "type")
            .addParameter(Object.class, "value")
            .addJavadoc("The value an authored {@code value} binds as in a column of {@code type}, or {@code null}\n"
                + "when it binds as none: the column's own coercion, except that a number which would\n"
                + "wrap, or which does not fit the column's precision, is refused.\n")
            .addStatement("if (value == null || !inRange(type, value)) return null")
            .addStatement("$T trip = trip(type, null, value)", tripOfT)
            .addStatement("if (trip == null) return null")
            .addStatement("$T number = numericValue(trip)", BIG_DECIMAL)
            .addStatement("$T input = readNumber(value)", BIG_DECIMAL)
            .beginControlFlow("if (number != null && input != null && number.compareTo(input) != 0\n"
                + "&& number.compareTo(input.setScale(0, $T.DOWN)) != 0)", ROUNDING_MODE)
            .addComment("The column holds neither the number the client wrote nor its integral part: a wrap.")
            .addStatement("return null")
            .endControlFlow()
            .addStatement("return fitsPrecision(type, number) ? trip.canonical : null")
            .build();

        var fromWire = MethodSpec.methodBuilder("fromWire")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(dataTypeOfT, "type")
            .addParameter(Object.class, "value")
            .addJavadoc("The value a client's wire {@code value} binds as in a column of {@code type}, by the\n"
                + "column's own coercion, or {@code null} when {@code value} is {@code null}, when that coercion\n"
                + "answers {@code null}, or when the value is too large to be a value of the column, which is\n"
                + "decided before anything parses it.\n")
            .addStatement("if (value == null || !inRange(type, value)) return null")
            .addStatement("return $T.val(value, type).getValue()", DSL)
            .build();

        var folded = MethodSpec.methodBuilder("folded")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(dataTypeOfT, "type")
            .addParameter(String.class, "text")
            .addJavadoc("What the column's converter gives back for {@code text} parsed as its user type,\n"
                + "when that is not the parsed value; {@code null} when the converter gives the value back,\n"
                + "the text does not parse, or the column's text is not parsed as its user type.\n")
            .addStatement("$T parseClass = parseClass(type)", classWildcard)
            .addStatement("if (text == null || parseClass == null || !inRange(type, text)) return null")
            .addStatement("$T trip = trip(type, parseClass, text)", tripOfT)
            .addStatement("return trip == null || $T.deepEquals(trip.parsed, trip.canonical) ? null : trip.canonical",
                Objects.class)
            .build();

        var fromDatabase = MethodSpec.methodBuilder("fromDatabase")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(dataTypeOfT, "type")
            .addParameter(Object.class, "value")
            .addJavadoc("The value {@code value}, read as the column's database value, names in a column of\n"
                + "{@code type}, or {@code null} when it names none: parsed as the database type, taken through\n"
                + "the converter, and fitting the column's precision. A {@code java.sql.Date} column reads\n"
                + "{@code value} as a date-time, so the time of day {@code toText} wrote survives. Asked only\n"
                + "of a column {@code writtenByDatabase} answers {@code false} for.\n")
            .addStatement("if (value == null || !inRange(type, value)) return null")
            .beginControlFlow("try")
            .addStatement("Object database = databaseValue(type.getSQLDataType(), value)")
            .addStatement("if (database == null) return null")
            .addStatement("$T canonical = fromDatabaseValue(type.getConverter(), database)", t)
            .addStatement("if (canonical == null) return null")
            .addStatement("return fitsPrecision(type, numericValue(new $T<>(canonical, canonical, database)))"
                + " ? canonical : null", TRIP)
            .nextControlFlow("catch ($T | $T e)", IllegalArgumentException.class, DATA_TYPE_EXCEPTION)
            .addStatement("return null")
            .endControlFlow()
            .build();

        // The database value a cursor element names. java.sql.Date is the one date class that holds a
        // time of day, and SQLDataType.DATE.convert drops it, so such a column parses the element as a
        // LocalDateTime and coerces that to the column: the inverse of toText's isDate() branch, both
        // legs in the JVM's zone. Where the date-time parse refuses the element (an offset), and for
        // every other column, the plain database-type parse answers, as it always has.
        var databaseValue = MethodSpec.methodBuilder("databaseValue")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(Object.class)
            .addParameter(dataTypeWildcard, "sql")
            .addParameter(Object.class, "value")
            .beginControlFlow("if (sql.isDate() && sql.getType() == java.sql.Date.class)")
            .addStatement("$T t = $T.LOCALDATETIME.convert(value)", LOCAL_DATE_TIME, SQL_DATA_TYPE)
            .addStatement("if (t != null) return coerced(t, sql)")
            .endControlFlow()
            .addStatement("return sql.convert(value)")
            .build();

        // Generic over the converter's database type, as roundTrip is, so handing the parsed database
        // value to from() type-checks in Java 17 against the wildcard getConverter() returns.
        var fromDatabaseValue = MethodSpec.methodBuilder("fromDatabaseValue")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(d)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(ParameterizedTypeName.get(CONVERTER, d, t), "converter")
            .addParameter(Object.class, "database")
            .addStatement("return converter.from(converter.fromType().cast(database))")
            .build();

        // Branches on the SQL type, not the value's class, and coerces through jOOQ inside each
        // branch, so a value of any class the column admits lands on one form. Timestamp with time
        // zone is tested before timestamp; an INSTANT column is placed at UTC itself, since jOOQ's
        // Instant-to-OffsetDateTime coercion uses the JVM's zone. Asked only of a column
        // writtenByDatabase answers false for, which has a SQL type.
        var literal = MethodSpec.methodBuilder("literal")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("The value the database stores for a generated enum constant, and any other value unchanged.\n")
            .returns(Object.class)
            .addParameter(Object.class, "value")
            .addStatement("return value instanceof $T e ? e.getLiteral() : value", ENUM_TYPE)
            .build();

        var toText = MethodSpec.methodBuilder("toText")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(TEXT)
            .addParameter(dataTypeWildcard, "type")
            .addParameter(Object.class, "value")
            .addJavadoc("The cursor text of {@code value}, a non-null database value of a column of {@code type}\n"
                + "that {@code writtenByDatabase} gives to Java, and whether it is a JSON literal written bare\n"
                + "rather than a JSON string.\n")
            .addStatement("$T sql = type.getSQLDataType()", dataTypeWildcard)
            .beginControlFlow("if (sql.isBoolean())")
            .addStatement("Boolean b = coerced(value, $T.BOOLEAN)", SQL_DATA_TYPE)
            .addStatement("if (b != null) return new $T(b.toString(), true)", TEXT)
            .nextControlFlow("else if (sql.isNumeric())")
            .addStatement("$T n = coerced(value, $T.NUMERIC)", BIG_DECIMAL, SQL_DATA_TYPE)
            .addStatement("if (n != null) return new $T(n.stripTrailingZeros().toPlainString(), true)", TEXT)
            .nextControlFlow("else if (sql.isTimestampWithTimeZone())")
            .addStatement("$T t", OFFSET_DATE_TIME)
            .beginControlFlow("if (sql.getType() == $T.class)", INSTANT)
            .addStatement("$T i = coerced(value, $T.INSTANT)", INSTANT, SQL_DATA_TYPE)
            .addStatement("t = i == null ? null : i.atOffset($T.UTC)", ZONE_OFFSET)
            .nextControlFlow("else")
            .addStatement("t = coerced(value, $T.OFFSETDATETIME)", SQL_DATA_TYPE)
            .endControlFlow()
            .beginControlFlow("if (t != null)")
            .addStatement("String offset = t.getOffset().getTotalSeconds() == 0 ? \"Z\" : t.getOffset().getId()")
            .addStatement("return new $T($L.format(t) + fraction(t.getNano()) + offset, false)", TEXT, SECONDS)
            .endControlFlow()
            .nextControlFlow("else if (sql.isTimestamp())")
            .addStatement("$T t = coerced(value, $T.LOCALDATETIME)", LOCAL_DATE_TIME, SQL_DATA_TYPE)
            .addStatement("if (t != null) return new $T($L.format(t) + (t.getNano() == 0 ? \"\" : fraction(t.getNano())), false)",
                TEXT, SECONDS)
            .nextControlFlow("else if (sql.isDate())")
            .addStatement("$T t = coerced(value, $T.LOCALDATETIME)", LOCAL_DATE_TIME, SQL_DATA_TYPE)
            .addStatement("if (t != null) return new $T($L.format(t), false)", TEXT, SECONDS)
            .endControlFlow()
            .addStatement("return new $T(value.toString(), false)", TEXT)
            .build();

        // isDate, isTimestamp and isTimestampWithTimeZone rather than isDateTime, which answers for
        // time as well, a type whose fraction of a second jOOQ's reading can drop.
        var writtenByDatabase = MethodSpec.methodBuilder("writtenByDatabase")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(dataTypeWildcard, "type")
            .addJavadoc("Whether a cursor element for a column of {@code type} is written and read by the database:\n"
                + "{@code false} when the column's SQL type is numeric, boolean, character, date, timestamp,\n"
                + "timestamp with time zone, uuid or enum, whose Java reading is exact; {@code true} for every\n"
                + "other column, one with no SQL type among them.\n")
            .addStatement("$T sql = type.getSQLDataType()", dataTypeWildcard)
            .addStatement("return sql == null || !(sql.isNumeric() || sql.isBoolean() || sql.isString() || sql.isDate()\n"
                + "|| sql.isTimestamp() || sql.isTimestampWithTimeZone() || sql.isUUID() || sql.isEnum())")
            .build();

        // jOOQ's own coercion, the one the generated code binds with; null where it refuses the value.
        var coerced = MethodSpec.methodBuilder("coerced")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(t)
            .addParameter(Object.class, "value")
            .addParameter(dataTypeOfT, "type")
            .beginControlFlow("try")
            .addStatement("return $T.val(value, type).getValue()", DSL)
            .nextControlFlow("catch ($T | $T e)", IllegalArgumentException.class, DATA_TYPE_EXCEPTION)
            .addStatement("return null")
            .endControlFlow()
            .build();

        // A fraction of a second to six digits, or nine when the value needs them.
        var fraction = MethodSpec.methodBuilder("fraction")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(String.class)
            .addParameter(int.class, "nanos")
            .addStatement("return nanos % 1000 == 0 ? $T.format(\".%06d\", nanos / 1000) : $T.format(\".%09d\", nanos)",
                String.class, String.class)
            .build();

        // Which class a key slot's text is parsed as, off the column alone: the decision the
        // generator made per slot before, now made where the column is.
        var parseClass = MethodSpec.methodBuilder("parseClass")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(classWildcard)
            .addParameter(dataTypeWildcard, "type")
            .addJavadoc("The class text over a column of {@code type} is parsed as: the converter's user type,\n"
                + "where a converter sits on the column and jOOQ has a text form for that type, else\n"
                + "{@code null}, the column's own coercion parsing it.\n")
            .addStatement("$T user = type.getType()", classWildcard)
            .addStatement("$T database = type.getConverter().fromType()", classWildcard)
            .addStatement("return !user.equals(database) && TEXT_FORM_CLASSES.contains(user) ? user : null")
            .build();

        var textFormClasses = MethodSpec.methodBuilder("textFormClasses")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(ParameterizedTypeName.get(ClassName.get(java.util.Set.class), classWildcard))
            .addJavadoc("The classes jOOQ has a built-in text form for: the type of every public static\n"
                + "{@code DataType} constant on {@code SQLDataType}, less {@code Object}, the {@code OTHER}\n"
                + "type, whose parse would accept any text. Read off the constants rather than asked per\n"
                + "class, because jOOQ answers an unknown class by logging a warning and throwing.\n")
            .addStatement("$T classes = new $T<>()", ParameterizedTypeName.get(ClassName.get(java.util.Set.class), classWildcard),
                java.util.HashSet.class)
            .beginControlFlow("for ($T field : $T.class.getFields())", java.lang.reflect.Field.class, SQL_DATA_TYPE)
            .beginControlFlow("if ($T.isStatic(field.getModifiers()) && $T.class.isAssignableFrom(field.getType()))",
                java.lang.reflect.Modifier.class, DATA_TYPE)
            .beginControlFlow("try")
            .addStatement("classes.add((($T) field.get(null)).getType())", dataTypeWildcard)
            .nextControlFlow("catch ($T e)", IllegalAccessException.class)
            .addStatement("throw new $T(e)", IllegalStateException.class)
            .endControlFlow()
            .endControlFlow()
            .endControlFlow()
            .addStatement("classes.remove($T.class)", Object.class)
            .addStatement("return $T.copyOf(classes)", java.util.Set.class)
            .build();

        var trip = MethodSpec.methodBuilder("trip")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(t)
            .returns(tripOfT)
            .addParameter(dataTypeOfT, "type")
            .addParameter(classWildcard, "parseClass")
            .addParameter(Object.class, "input")
            .beginControlFlow("try")
            .addStatement("$T user = parseClass == null ? type.convert(input)\n"
                + ": type.getType().cast($T.val(input, parseClass).getValue())", t, DSL)
            .addStatement("return user == null ? null : roundTrip(type.getConverter(), user)")
            .nextControlFlow("catch ($T | $T e)", IllegalArgumentException.class, DATA_TYPE_EXCEPTION)
            .addStatement("return null")
            .endControlFlow()
            .build();

        // Generic over the converter's database type so the to-and-back trip type-checks in Java 17
        // against the wildcard getConverter() returns.
        var roundTrip = MethodSpec.methodBuilder("roundTrip")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addTypeVariable(d)
            .addTypeVariable(t)
            .returns(tripOfT)
            .addParameter(ParameterizedTypeName.get(CONVERTER, d, t), "converter")
            .addParameter(t, "user")
            .addStatement("$T database = converter.to(user)", d)
            .addStatement("if (database == null) return null")
            .addStatement("$T canonical = converter.from(database)", t)
            .addStatement("return canonical == null ? null : new $T<>(user, canonical, database)", TRIP)
            .build();

        var numericValue = MethodSpec.methodBuilder("numericValue")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(BIG_DECIMAL)
            .addParameter(tripWildcard, "trip")
            .addCode("// The canonical value when it is a number, else the database value: a converter over a\n"
                + "// numeric column exposes its number on whichever side holds one.\n")
            .addStatement("if (trip.canonical instanceof $T n) return toBigDecimal(n)", Number.class)
            .addStatement("if (trip.database instanceof $T n) return toBigDecimal(n)", Number.class)
            .addStatement("return null")
            .build();

        var readNumber = MethodSpec.methodBuilder("readNumber")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(BIG_DECIMAL)
            .addParameter(Object.class, "value")
            .addStatement("if (value instanceof $T n) return toBigDecimal(n)", Number.class)
            .beginControlFlow("if (value instanceof $T s)", String.class)
            .addComment("Trimmed as jOOQ trims before it parses, so a padded number keeps its coercion.")
            .beginControlFlow("try")
            .addStatement("return new $T(s.trim())", BIG_DECIMAL)
            .nextControlFlow("catch ($T e)", NumberFormatException.class)
            .addStatement("return null")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return null")
            .build();

        var toBigDecimal = MethodSpec.methodBuilder("toBigDecimal")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(BIG_DECIMAL)
            .addParameter(Number.class, "n")
            .addStatement("if (n instanceof $T b) return b", BIG_DECIMAL)
            .addStatement("if (n instanceof $T b) return new $T(b)", BIG_INTEGER, BIG_DECIMAL)
            .beginControlFlow("if (n instanceof $T || n instanceof $T || n instanceof $T || n instanceof $T)",
                Long.class, Integer.class, Short.class, Byte.class)
            .addStatement("return $T.valueOf(n.longValue())", BIG_DECIMAL)
            .endControlFlow()
            .beginControlFlow("try")
            .addStatement("return new $T(n.toString())", BIG_DECIMAL)
            .nextControlFlow("catch ($T e)", NumberFormatException.class)
            .addComment("NaN, an infinity, or a Number subtype with no decimal spelling: no number to check.")
            .addStatement("return null")
            .endControlFlow()
            .build();

        var fitsPrecision = MethodSpec.methodBuilder("fitsPrecision")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(dataTypeWildcard, "type")
            .addParameter(BIG_DECIMAL, "number")
            .addCode("// Only a numeric column's precision bounds a number; a temporal type's precision counts\n"
                + "// fractional seconds.\n")
            .beginControlFlow("if (number == null || !type.isNumeric() || !type.hasPrecision() || type.precision() <= 0"
                + " || number.signum() == 0)")
            .addStatement("return true")
            .endControlFlow()
            .addStatement("int scale = type.hasScale() ? type.scale() : 0")
            .addStatement("$T stripped = number.stripTrailingZeros()", BIG_DECIMAL)
            .addStatement("int integerDigits = $T.max(0, stripped.precision() - stripped.scale())", Math.class)
            .addStatement("int fractionDigits = $T.max(0, stripped.scale())", Math.class)
            .addStatement("return integerDigits <= type.precision() - scale && fractionDigits <= scale")
            .build();

        // Runs before anything parses or rescales the value, so its own cost is what bounds every
        // entry point's: a length test on text, a scale and a bit length on a number, and a precision
        // read only once those have bounded the number's size.
        var inRange = MethodSpec.methodBuilder("inRange")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(boolean.class)
            .addParameter(dataTypeWildcard, "type")
            .addParameter(Object.class, "value")
            .addJavadoc("Whether {@code value} is small enough to be read as a value of a column of {@code type}\n"
                + "at all: {@code false} for text over {@value #MAX_NUMBER_TEXT} characters, or a number with more\n"
                + "integer digits than the column's numeric class holds or more than {@value #MAX_DIGITS} fraction\n"
                + "digits, when either side of the column's converter is a number class. Its cost does not grow\n"
                + "with the value's exponent, so a value it passes parses and rescales cheaply, and every entry\n"
                + "point here answers {@code null} for one it refuses. Anything that is not a number, and any\n"
                + "value of a column with no number class, passes.\n")
            .addStatement("int digits = $T.min(integerDigits(type.getType()), integerDigits(type.getConverter().fromType()))",
                Math.class)
            .addStatement("if (digits == $T.MAX_VALUE) return true", Integer.class)
            .beginControlFlow("if (value instanceof $T s && s.length() > MAX_NUMBER_TEXT && s.trim().length() > MAX_NUMBER_TEXT)",
                String.class)
            .addComment("Parsing a digit string costs more than linear time in its length, in BigDecimal and in jOOQ.")
            .addStatement("return false")
            .endControlFlow()
            .addStatement("$T n = readNumber(value)", BIG_DECIMAL)
            .addStatement("if (n == null) return true")
            .addComment("Every decimal digit takes under four bits, so a number within both bounds has a bit length")
            .addComment("under 8 * MAX_DIGITS, and precision() is cheap on one that passes this test.")
            .addStatement("if (n.scale() > MAX_DIGITS || n.unscaledValue().bitLength() > 8 * MAX_DIGITS) return false")
            .addStatement("return (long) n.precision() - n.scale() <= digits")
            .build();

        // Integer digits enough for every value of the class; Integer.MAX_VALUE for no number class.
        var integerDigits = MethodSpec.methodBuilder("integerDigits")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(int.class)
            .addParameter(classWildcard, "c")
            .addStatement("if (c == null || !$T.class.isAssignableFrom(c)) return $T.MAX_VALUE", Number.class, Integer.class)
            .addStatement("if (c == $T.class || c == $T.class) return 3", Byte.class, U_BYTE)
            .addStatement("if (c == $T.class || c == $T.class) return 5", Short.class, U_SHORT)
            .addStatement("if (c == $T.class || c == $T.class) return 10", Integer.class, U_INTEGER)
            .addStatement("if (c == $T.class) return 19", Long.class)
            .addStatement("if (c == $T.class) return 20", U_LONG)
            .addStatement("if (c == $T.class) return 39", Float.class)
            .addStatement("if (c == $T.class) return 309", Double.class)
            .addStatement("return MAX_DIGITS")
            .build();

        var tripClass = TypeSpec.classBuilder("Trip")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .addTypeVariable(t)
            .addJavadoc("One successful column trip: the user value it started from, the database value that went\n"
                + "to, and the canonical user value that came back.\n")
            .addField(FieldSpec.builder(t, "parsed", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(t, "canonical", Modifier.PRIVATE, Modifier.FINAL).build())
            .addField(FieldSpec.builder(Object.class, "database", Modifier.PRIVATE, Modifier.FINAL).build())
            .addMethod(MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PRIVATE)
                .addParameter(t, "parsed")
                .addParameter(t, "canonical")
                .addParameter(Object.class, "database")
                .addStatement("this.parsed = parsed")
                .addStatement("this.canonical = canonical")
                .addStatement("this.database = database")
                .build())
            .build();

        // DataType.convert(Object) is deprecated for removal in jOOQ 3.20 with no public
        // Object-to-T successor; the same suppression NodeIdEncoder carries. This class holds the
        // one decode-side call to it.
        var suppressRemoval = AnnotationSpec.builder(SuppressWarnings.class)
            .addMember("value", "{$S, $S}", "deprecation", "removal")
            .build();
        var textRecord = TypeSpec.recordBuilder("Text")
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("A database value's cursor text; {@code literal} when it is written bare, not as a JSON string.\n")
            .recordConstructor(MethodSpec.constructorBuilder()
                .addParameter(String.class, "text")
                .addParameter(boolean.class, "literal")
                .build())
            .build();

        var spec = TypeSpec.classBuilder(CLASS_NAME)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(suppressRemoval)
            .addJavadoc("Whether a decoded value is a value of its column, and which one, which party writes a\n"
                + "column's cursor element, and the cursor text Java writes a database value as. Static,\n"
                + "non-extendable; see {@code ColumnValuesClassGenerator} for the contract.\n")
            .addField(FieldSpec.builder(ParameterizedTypeName.get(ClassName.get(java.util.Set.class), classWildcard),
                    "TEXT_FORM_CLASSES", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("textFormClasses()").build())
            .addField(FieldSpec.builder(int.class, "MAX_DIGITS", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The most fraction digits a number read as a column value may carry, and the most integer\n"
                    + "digits on a column whose number class sets no smaller bound: no key a client sends\n"
                    + "approaches it, and a number this size costs microseconds to rescale.\n")
                .initializer("1000").build())
            .addField(FieldSpec.builder(int.class, "MAX_NUMBER_TEXT", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The longest text, once trimmed, read as a value of a numeric column: both digit bounds,\n"
                    + "a sign, a point and an exponent.\n")
                .initializer("2 * MAX_DIGITS + 16").build())
            .addField(FieldSpec.builder(DATE_TIME_FORMATTER, SECONDS, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer("$T.ofPattern($S)", DATE_TIME_FORMATTER, "uuuu-MM-dd'T'HH:mm:ss")
                .build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
            .addMethod(writtenByDatabase)
            .addMethod(inRange)
            .addMethod(exact)
            .addMethod(coerce)
            .addMethod(fromWire)
            .addMethod(folded)
            .addMethod(fromDatabase)
            .addMethod(databaseValue)
            .addMethod(fromDatabaseValue)
            .addMethod(toText)
            .addMethod(literal)
            .addMethod(coerced)
            .addMethod(fraction)
            .addMethod(parseClass)
            .addMethod(textFormClasses)
            .addMethod(trip)
            .addMethod(roundTrip)
            .addMethod(numericValue)
            .addMethod(readNumber)
            .addMethod(toBigDecimal)
            .addMethod(fitsPrecision)
            .addMethod(integerDigits)
            .addType(tripClass)
            .addType(textRecord)
            .build();
        return List.of(spec);
    }
}
