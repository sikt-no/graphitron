-- The table-types stage's own defects: what a type's bound table answers about the type's @node key,
-- its node metadata and its @discriminate and @discriminator, at the application the author edits.
-- A @node with nothing to build an id from. It pinned no columns, its bound table publishes no node
-- metadata, and the table has no primary key, which are the three tiers NodeKeyColumns tries in
-- turn; with all three silent the node has no key. Metadata a class publishes and graphitron cannot
-- use is no row of sql_node_metadata, so such a table is judged here as well as warned about by
-- NODE_METADATA_UNREADABLE. The detail is the table.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'NODE_WITHOUT_KEY' AS code, b.table_name AS detail, 'table-types' AS stage
  FROM graphql_directive_application n
  JOIN graphitron_tabletype b ON b.graph_name = n.graph_name AND b.type_name = n.coordinate
 WHERE n.graph_name = ?1 AND (n.directive_name = 'node' AND n.ordinal = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_node_keycolumn_entry e
                    WHERE e.graph_name = n.graph_name AND e.source_name = n.source_name
                      AND e.application_line = n.source_line
                      AND e.application_column = n.source_column)
   AND NOT EXISTS (SELECT 1 FROM sql_node_metadata m
                    WHERE m.source_name = b.table_source_name AND m.table_schema = b.table_schema
                      AND m.table_name = b.table_name)
   AND NOT EXISTS (SELECT 1 FROM sql_primary_key pk
                    WHERE pk.source_name = b.table_source_name AND pk.table_schema = b.table_schema
                      AND pk.table_name = b.table_name))
UNION ALL
-- A table whose class declares node metadata graphitron cannot use, so a type over it encodes its
-- ids from the fallback tiers. Reported at each bound type's @table, on NODE_TYPE_ID_SHARED's terms,
-- and saying that the attempt failed rather than how. The detail is the table.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'NODE_METADATA_UNREADABLE' AS code, b.table_name AS detail, 'table-types' AS stage
  FROM graphitron_tabletype b
  JOIN graphql_directive_application t
    ON t.graph_name = b.graph_name AND t.coordinate = b.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
  JOIN sql_node_metadata_unreadable u
    ON u.source_name = b.table_source_name AND u.table_schema = b.table_schema
   AND u.table_name = b.table_name
 WHERE b.graph_name = ?1
UNION ALL
-- A table whose class declares a legacy key-columns array graphitron cannot use. No tier falls back
-- for it, so unlike NODE_METADATA_UNREADABLE it stops the build: every stored id in the old shape
-- would otherwise fail to decode at runtime. Reported at each bound type's @table. The detail is the
-- table.
SELECT t.graph_name, t.source_name, t.source_line, t.source_column,
       'NODE_LEGACY_METADATA_UNREADABLE' AS code, b.table_name AS detail, 'table-types' AS stage
  FROM graphitron_tabletype b
  JOIN graphql_directive_application t
    ON t.graph_name = b.graph_name AND t.coordinate = b.type_name
   AND t.directive_name = 'table' AND t.ordinal = 0
  JOIN sql_node_legacy_key_unreadable u
    ON u.source_name = b.table_source_name AND u.table_schema = b.table_schema
   AND u.table_name = b.table_name
 WHERE b.graph_name = ?1
UNION ALL
-- A @discriminate's per-member defects, one at the @discriminate whichever members it names: a member
-- with no table, or one with a table and no @discriminator. Raised from the members
-- graphitron_entry_defect_member_rule states, which the stage stores first.
SELECT DISTINCT m.graph_name, m.source_name, m.source_line, m.source_column, m.code,
       CAST(NULL AS VARCHAR) AS detail, 'table-types' AS stage
  FROM graphitron_entry_defect_member m
 WHERE m.graph_name = ?1 AND m.stage = 'table-types'
UNION ALL
-- A @discriminate on a container carrying no @table, which has no shared table to branch on, and one
-- bound to a table that resolved it to no column, the container having no row of
-- graphitron_discriminate_column, the one place the column is resolved: COLUMN_AMBIGUOUS where the
-- name written reaches several columns of the table, as a field's name does that two columns fold
-- onto, else DISCRIMINATE_UNKNOWN_COLUMN; the detail is the name written. A container whose @table
-- did not resolve is that defect instead.
SELECT d.graph_name, d.source_name, d.source_line, d.source_column,
       CASE WHEN ts.type_name IS NULL THEN 'DISCRIMINATE_WITHOUT_TABLE'
            WHEN EXISTS (SELECT 1 FROM sql_column_spelling sp
                          WHERE sp.source_name = tt.table_source_name AND sp.table_schema = tt.table_schema
                            AND sp.table_name = tt.table_name AND sp.spelling_upper = UPPER(d.on_column)
                            AND sp.reach > 1) THEN 'COLUMN_AMBIGUOUS'
            ELSE 'DISCRIMINATE_UNKNOWN_COLUMN' END AS code,
       CASE WHEN ts.type_name IS NULL THEN CAST(NULL AS VARCHAR) ELSE d.on_column END AS detail, 'table-types' AS stage
  FROM graphitron_ast_discriminate_entry d
  JOIN graphql_directive_application da
    ON da.graph_name = d.graph_name AND da.source_name = d.source_name
   AND da.source_line = d.source_line AND da.source_column = d.source_column
  LEFT JOIN graphitron_table_shaped_type ts ON ts.graph_name = da.graph_name AND ts.type_name = da.coordinate
  LEFT JOIN graphitron_tabletype tt ON tt.graph_name = da.graph_name AND tt.type_name = da.coordinate
 WHERE d.graph_name = ?1 AND (ts.type_name IS NULL
    OR tt.type_name IS NOT NULL AND NOT EXISTS (SELECT 1 FROM graphitron_discriminate_column dc
                    WHERE dc.graph_name = da.graph_name AND dc.type_name = da.coordinate))
UNION ALL
-- A @discriminator value that is not among the literals of the enum its container's column binds,
-- the column being the container's graphitron_discriminate_column, and the detail the database enum
-- type, whose literals are sql_enum_binding_literal's.
SELECT DISTINCT v.graph_name, v.source_name, v.source_line, v.source_column, 'DISCRIMINATOR_NOT_IN_DOMAIN' AS code,
       eb.type_name AS detail, 'table-types' AS stage
  FROM graphitron_ast_discriminator_entry v
  JOIN graphql_directive_application va
    ON va.graph_name = v.graph_name AND va.source_name = v.source_name
   AND va.source_line = v.source_line AND va.source_column = v.source_column
  JOIN graphitron_type_member m ON m.graph_name = va.graph_name AND m.member_type_name = va.coordinate
  JOIN graphitron_discriminate_column dc ON dc.graph_name = m.graph_name AND dc.type_name = m.container_name
  JOIN sql_column c
    ON c.source_name = dc.table_source_name AND c.table_schema = dc.table_schema
   AND c.table_name = dc.table_name AND c.column_name = dc.column_name
  JOIN sql_enum_binding eb ON eb.source_name = c.source_name AND eb.class_fqn = c.binding_type
 WHERE v.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM sql_enum_binding_literal el
                    WHERE el.source_name = eb.source_name AND el.class_fqn = eb.class_fqn
                      AND el.literal = v.discriminator_value))
