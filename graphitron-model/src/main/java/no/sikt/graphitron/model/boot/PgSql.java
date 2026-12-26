package no.sikt.graphitron.model.boot;

import org.jooq.Configuration;
import org.jooq.SQLDialect;
import org.jooq.conf.RenderNameCase;
import org.jooq.conf.RenderQuotedNames;
import org.jooq.conf.Settings;
import org.jooq.impl.DefaultConfiguration;

import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Spike: the fact schema's H2 spelling as PostgreSQL reads it, and the catalog H2 answers from. */
public final class PgSql {

    /** The dialect every statement on the store renders in. */
    public static final SQLDialect DIALECT = SQLDialect.POSTGRES;

    static final String READER = "graphitron_reader";

    private static final Pattern GENERATED =
        Pattern.compile("(?i)(\\w+)\\s+[A-Z]+\\s+GENERATED\\s+ALWAYS\\s+AS\\s*\\(");

    private PgSql() {}

    /** The generated classes carry H2's upper-case names, which the server folds the other way. */
    static Configuration configuration(Connection connection) {
        return new DefaultConfiguration().set(connection).set(DIALECT).set(new Settings()
            .withRenderMapping(new org.jooq.conf.RenderMapping().withDefaultSchema("PUBLIC"))
            .withRenderNameCase(RenderNameCase.LOWER).withRenderQuotedNames(RenderQuotedNames.ALWAYS));
    }

    static final String FUNCTIONS = """
        create extension fuzzystrmatch;
        create function graphitron_levenshtein(a text, b text) returns int language sql immutable parallel safe
          as 'select levenshtein(a, b)';
        create function locate(needle text, hay text) returns int language sql immutable parallel safe
          as 'select strpos(hay, needle)';
        create role graphitron_reader login;
        """;

    /** One statement of the schema, respelt; empty where the server has no use for it. */
    static String ddl(String statement) {
        String head = statement.lines().filter(l -> !l.isBlank() && !l.stripLeading().startsWith("--"))
            .findFirst().orElse("").stripLeading();
        if (head.startsWith("CREATE ALIAS") || head.startsWith("CREATE USER") || head.startsWith("GRANT ")) {
            return "";
        }
        return head.startsWith("CREATE TABLE") ? table(uncommented(statement)) : statement.replace("INFORMATION_SCHEMA", "STORE_INFO");
    }

    private static String uncommented(String sql) {
        var out = new StringBuilder(sql.length());
        boolean quoted = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && c == '-' && sql.startsWith("--", i)) {
                int end = sql.indexOf('\n', i);
                if (end < 0) {
                    break;
                }
                i = end;
                c = '\n';
            }
            out.append(c);
        }
        return out.toString();
    }

    /** Generated columns are stored, and none reads another: each is written out where one is read. */
    private static String table(String sql) {
        var generated = new LinkedHashMap<String, String>();
        var matcher = GENERATED.matcher(sql);
        var out = new StringBuilder();
        int at = 0;
        while (matcher.find(at)) {
            int depth = 1;
            int i = matcher.end();
            for (boolean quoted = false; depth > 0; i++) {
                char c = sql.charAt(i);
                if (c == '\'') {
                    quoted = !quoted;
                } else if (!quoted) {
                    depth += c == '(' ? 1 : c == ')' ? -1 : 0;
                }
            }
            String expression = sql.substring(matcher.end(), i - 1);
            for (var earlier : generated.entrySet()) {
                expression = expression.replaceAll("\\b" + earlier.getKey() + "\\b",
                    Matcher.quoteReplacement("(" + earlier.getValue() + ")"));
            }
            generated.put(matcher.group(1), expression);
            out.append(sql, at, matcher.end()).append(expression
                    .replaceAll("(?i)DATEDIFF\\(MILLISECOND, *(\\w+), *(\\w+)\\)",
                        "CAST(EXTRACT(EPOCH FROM $2 - $1) * 1000 AS BIGINT)")
                    .replace("'($1:)'", "'(\\1:)'"))
                .append(") STORED");
            at = i;
        }
        return out.append(sql.substring(at)).toString()
            .replaceAll("(?m)^(\\s*)(collate|collation)(\\s)", "$1\"$2\"$3");
    }

    /** What the store reads of H2's INFORMATION_SCHEMA, held as tables since the schema never changes. */
    static final String CATALOG = """
        create schema store_info;
        create view store_info.tables as
          select 'PUBLIC' as table_schema, upper(c.relname) as table_name,
                 case c.relkind when 'v' then 'VIEW' else 'BASE TABLE' end as table_type,
                 obj_description(c.oid) as remarks
            from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'v');
        create view store_info.columns as
          select 'PUBLIC' as table_schema, upper(c.relname) as table_name, upper(a.attname) as column_name,
                 row_number() over (partition by c.oid order by a.attnum)::int as ordinal_position,
                 case format_type(a.atttypid, null) when 'timestamp without time zone' then 'TIMESTAMP'
                   when 'text' then 'CHARACTER VARYING' else upper(format_type(a.atttypid, null)) end as data_type,
                 case when a.attnotnull then 'NO' else 'YES' end as is_nullable,
                 case a.attgenerated when 's' then 'ALWAYS' else 'NEVER' end as is_generated,
                 case a.attgenerated when 's' then pg_get_expr(d.adbin, d.adrelid) end as generation_expression,
                 case when a.attgenerated = '' then pg_get_expr(d.adbin, d.adrelid) end as column_default,
                 col_description(c.oid, a.attnum) as remarks
            from pg_class c join pg_attribute a on a.attrelid = c.oid and a.attnum > 0 and not a.attisdropped
            left join pg_attrdef d on d.adrelid = c.oid and d.adnum = a.attnum
           where c.relnamespace = 'public'::regnamespace and c.relkind in ('r', 'v');
        create function store_info.definition(v oid) returns text language sql stable
          set search_path = pg_catalog as 'select rtrim(pg_get_viewdef(v), '';'')';
        create view store_info.views as
          select 'PUBLIC' as table_schema, upper(c.relname) as table_name, store_info.definition(c.oid) as view_definition
            from pg_class c where c.relnamespace = 'public'::regnamespace and c.relkind = 'v';
        create view store_info.k as
          select k.*, lpad(k.oid::text, 12, '0') || '_' || upper(k.conname) as constraint_name,
                 upper(c.relname) as table_name
            from pg_constraint k join pg_class c on c.oid = k.conrelid
           where c.relnamespace = 'public'::regnamespace;
        create view store_info.table_constraints as
          select 'PUBLIC' as table_schema, 'PUBLIC' as constraint_schema, table_name, constraint_name,
                 case contype when 'p' then 'PRIMARY KEY' when 'u' then 'UNIQUE' when 'f' then 'FOREIGN KEY'
                   else 'CHECK' end as constraint_type
            from store_info.k k;
        create view store_info.key_column_usage as
          select 'PUBLIC' as table_schema, 'PUBLIC' as constraint_schema, k.table_name, k.constraint_name,
                 upper(a.attname) as column_name, u.n::int as ordinal_position
            from store_info.k k cross join lateral unnest(k.conkey) with ordinality u(num, n)
            join pg_attribute a on a.attrelid = k.conrelid and a.attnum = u.num
           where k.contype in ('p', 'u', 'f');
        create view store_info.referential_constraints as
          select 'PUBLIC' as constraint_schema, f.constraint_name, p.constraint_name as unique_constraint_name,
                 case f.confdeltype when 'c' then 'CASCADE' when 'n' then 'SET NULL' else 'NO ACTION' end as delete_rule
            from store_info.k f join store_info.k p on p.conindid = f.conindid and p.contype in ('p', 'u')
           where f.contype = 'f';
        create view store_info.check_constraints as
          select 'PUBLIC' as constraint_schema, constraint_name, pg_get_expr(conbin, conrelid) as check_clause
            from store_info.k k where contype = 'c';
        create view store_info.indexes as
          select 'PUBLIC' as index_schema, 'PUBLIC' as table_schema, upper(t.relname) as table_name,
                 upper(i.relname) as index_name,
                 case when x.indisprimary then 'PRIMARY KEY' when x.indisunique then 'UNIQUE INDEX' else 'INDEX' end
                   as index_type_name
            from pg_index x join pg_class i on i.oid = x.indexrelid join pg_class t on t.oid = x.indrelid
           where t.relnamespace = 'public'::regnamespace;
        create view store_info.index_columns as
          select 'PUBLIC' as index_schema, 'PUBLIC' as table_schema, upper(t.relname) as table_name,
                 upper(i.relname) as index_name, upper(a.attname) as column_name, u.n::int as ordinal_position
            from pg_index x join pg_class i on i.oid = x.indexrelid join pg_class t on t.oid = x.indrelid
           cross join lateral unnest(x.indkey) with ordinality u(num, n)
            join pg_attribute a on a.attrelid = t.oid and a.attnum = u.num
           where t.relnamespace = 'public'::regnamespace;
        """;

    static final String GRANTS = """
        alter default privileges in schema public grant select on tables to graphitron_reader;
        grant usage on schema public, store_info to graphitron_reader;
        grant select on all tables in schema public, store_info to graphitron_reader;
        """;
}
