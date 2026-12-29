-- Pivot column defect rule: the rows the occurrence-bindings stage writes into graphitron_entry_defect for
-- the columns a @pivot names, each at the argument naming it, so a pivot naming two wrong columns gives
-- two rows. For example @pivot(on: "language", value: "title_txt") over film_translation gives one
-- COLUMN_UNRESOLVED row at on:.
--
-- An on: or value: that no column of the table the path reaches is spelled as. A path that stopped
-- reaches no table and draws its own defect alone. A field another claim contends at is the
-- CLAIMS_CONFLICT alone, and one returning a table's row or an @error type is
-- PIVOT_PROJECTION_BOUND's. Once per
-- argument however many occurrences the field has, the detail the spelling.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'COLUMN_UNRESOLVED' AS code, MIN(CASE a.name WHEN 'on' THEN p.on_column ELSE p.value_column END) AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = p.graph_name AND a.source_name = p.source_name
   AND a.parent_line = p.source_line AND a.parent_column = p.source_column AND a.name IN ('on', 'value')
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column AND d.ordinal = 0
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_join_path jp ON jp.graph_name = o.graph_name AND jp.coordinate = o.coordinate
 WHERE p.graph_name = ?1
   AND NOT EXISTS (SELECT 1 FROM sql_column_spelling cs
                    WHERE cs.source_name = jp.target_source_name AND cs.table_schema = jp.target_schema
                      AND cs.table_name = jp.target_table
                      AND cs.spelling_upper = UPPER(CASE a.name WHEN 'on' THEN p.on_column ELSE p.value_column END))
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = jp.graph_name AND tt.type_name = jp.target_type)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application er
                    WHERE er.graph_name = jp.graph_name AND er.coordinate = jp.target_type
                      AND er.directive_name = 'error')
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
UNION ALL
-- One that several columns of that table are spelled as.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'COLUMN_AMBIGUOUS', MIN(CASE a.name WHEN 'on' THEN p.on_column ELSE p.value_column END), 'occurrence-bindings'
  FROM graphitron_ast_pivot_entry p
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = p.graph_name AND a.source_name = p.source_name
   AND a.parent_line = p.source_line AND a.parent_column = p.source_column AND a.name IN ('on', 'value')
  JOIN graphql_directive_application d
    ON d.graph_name = p.graph_name AND d.source_name = p.source_name
   AND d.source_line = p.source_line AND d.source_column = p.source_column AND d.ordinal = 0
  JOIN graphitron_occurrence o
    ON o.graph_name = d.graph_name AND o.element_coordinate = d.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_join_path jp ON jp.graph_name = o.graph_name AND jp.coordinate = o.coordinate
 WHERE p.graph_name = ?1
   AND EXISTS (SELECT 1 FROM sql_column_spelling cs
                WHERE cs.source_name = jp.target_source_name AND cs.table_schema = jp.target_schema
                  AND cs.table_name = jp.target_table
                  AND cs.spelling_upper = UPPER(CASE a.name WHEN 'on' THEN p.on_column ELSE p.value_column END)
                  AND cs.reach > 1)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type tt
                    WHERE tt.graph_name = jp.graph_name AND tt.type_name = jp.target_type)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application er
                    WHERE er.graph_name = jp.graph_name AND er.coordinate = jp.target_type
                      AND er.directive_name = 'error')
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
UNION ALL
-- A value: column of a class the slots' scalar cannot be answered from, at value:. String takes text,
-- Boolean a boolean, Int and Float a number, and ID text or a number; String and ID take a database
-- enum too, by its literal. ID over a class that is none of Java's, none of jOOQ's and no array is not
-- judged, ID answering whatever text it gives, and neither is a scalar graphitron does not build in,
-- which takes what its own coercing takes. Slots of different scalars are PIVOT_SLOT_TYPES_DIFFER's
-- alone, and a slot that is a list or no scalar PIVOT_SLOT_NOT_SCALAR's, its siblings judged still. A
-- slot claiming a value of its own reads no aggregate. The detail is the column and its class.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'PIVOT_VALUE_TYPE_MISMATCH', MIN(sc.column_name || ': ' || sc.binding_type), 'occurrence-bindings'
  FROM graphitron_occurrence_pivot p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_directive_application d
    ON d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate AND d.directive_name = 'pivot'
   AND d.ordinal = 0
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = d.graph_name AND a.source_name = d.source_name
   AND a.parent_line = d.source_line AND a.parent_column = d.source_column AND a.name = 'value'
  JOIN sql_column sc
    ON sc.source_name = p.table_source_name AND sc.table_schema = p.table_schema
   AND sc.table_name = p.table_name AND sc.column_name = p.value_column_name
  JOIN graphitron_field s
    ON s.graph_name = p.graph_name AND s.type_name = p.target_type AND s.is_list = FALSE
   AND s.named_type IN ('String', 'ID', 'Boolean', 'Int', 'Float')
 WHERE p.graph_name = ?1
   AND NOT (s.named_type IN ('String', 'ID') AND sc.binding_type = 'java.lang.String')
   AND NOT (s.named_type = 'Boolean' AND sc.binding_type = 'java.lang.Boolean')
   AND NOT (s.named_type = 'ID' AND LEFT(sc.binding_type, 5) <> 'java.'
            AND LEFT(sc.binding_type, 9) <> 'org.jooq.' AND LEFT(sc.binding_type, 1) <> '[')
   AND NOT EXISTS (SELECT 1 FROM sql_number_binding nb
                    WHERE nb.source_name = sc.source_name AND nb.class_fqn = sc.binding_type
                      AND s.named_type IN ('Int', 'Float', 'ID'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_scalar_enum_literal el
                    WHERE el.graph_name = s.graph_name AND el.type_name = s.named_type
                      AND el.source_name = sc.source_name AND el.class_fqn = sc.binding_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field x
                     JOIN graphitron_type xt
                       ON xt.graph_name = x.graph_name AND xt.type_name = x.named_type AND xt.kind = 'SCALAR'
                    WHERE x.graph_name = s.graph_name AND x.type_name = s.type_name
                      AND x.is_list = FALSE AND x.named_type <> s.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim b
                    WHERE b.graph_name = s.graph_name AND b.coordinate = s.coordinate AND b.kind <> 'COLUMN')
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application y
                    WHERE y.graph_name = s.graph_name AND y.coordinate = s.coordinate
                      AND y.directive_name IN ('service', 'routine'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
UNION ALL
-- An on: column of a class no slot's token is converted to, at on:. A token is text, and is read as a
-- number, a boolean or a value of a database enum too. One bound to text or to Object is compared as the
-- text it is written as, whatever the database holds. A converter to any other class reads the token as
-- the database's value, true as a stored J or N say, so such a column is refused whatever it is bound
-- to. The detail is the column and its class.
SELECT a.graph_name, a.source_name, a.source_line, a.source_column,
       'PIVOT_ON_TYPE_UNSUPPORTED', MIN(sc.column_name || ': ' || sc.binding_type), 'occurrence-bindings'
  FROM graphitron_occurrence_pivot p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphql_directive_application d
    ON d.graph_name = o.graph_name AND d.coordinate = o.element_coordinate AND d.directive_name = 'pivot'
   AND d.ordinal = 0
  JOIN graphql_ast_applied_argument_entry a
    ON a.graph_name = d.graph_name AND a.source_name = d.source_name
   AND a.parent_line = d.source_line AND a.parent_column = d.source_column AND a.name = 'on'
  JOIN sql_column sc
    ON sc.source_name = p.table_source_name AND sc.table_schema = p.table_schema
   AND sc.table_name = p.table_name AND sc.column_name = p.on_column_name
 WHERE p.graph_name = ?1
   AND sc.binding_type NOT IN ('java.lang.String', 'java.lang.Object')
   AND NOT (sc.binding_type = sc.database_type
            AND sc.binding_type IN ('java.lang.Boolean', 'java.lang.Byte', 'java.lang.Short',
                                    'java.lang.Integer', 'java.lang.Long', 'java.math.BigInteger',
                                    'java.math.BigDecimal', 'java.lang.Double', 'java.lang.Float'))
   AND NOT EXISTS (SELECT 1 FROM sql_enum_binding eb
                    WHERE eb.source_name = sc.source_name AND eb.class_fqn = sc.binding_type
                      AND sc.binding_type = sc.database_type AND eb.type_name IS NOT NULL)
   AND NOT EXISTS (SELECT 1 FROM graphitron_claim_contender c
                    WHERE c.graph_name = d.graph_name AND c.coordinate = d.coordinate AND c.kind <> 'PIVOT')
 GROUP BY a.graph_name, a.source_name, a.source_line, a.source_column
