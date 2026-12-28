-- Source key selected rule: the rows the occurrence-bindings stage writes into
-- graphitron_occurrence_source_key, with the lift each starts per need,
-- for a child producer under a row graphitron selected, its declaring type's own or the one a
-- nesting field above it reads off. Where its one need's first hop is the whole path, keyed on the
-- key the hop's columns are exactly on its arrival, the target's, else on its departure, the
-- source's, a list's rows each its own key's; the step states either, by the columns, so a hop from a
-- table to itself is read the right way round. A load states a primary or unique key, never the
-- foreign key. Every other is keyed on the source's primary key; under a source with none, a path of
-- several hops is keyed on its first hop as a single hop is, and one whose first hop rides no key is
-- stated with no key constraint, which KEY_TABLE_WITHOUT_PRIMARY_KEY refuses at the field: nothing
-- tells its parents apart. A path stepping through a routine is the exception, keyed by the routine's
-- arguments. A producer with several needs, a union or an interface over several tables, is keyed on
-- the source's primary key: its needs share one source key, the one key every need's path leaves
-- from. A row per need, each starting the query walking that need, at its first hop where it stated
-- the key there, else at the key's own table; the source key is the same on every row. A producer
-- with no need states one row, walking none.
SELECT p.graph_name,
       p.coordinate,
       'COLUMNS' AS read,
       'ONE' AS arity,
       COALESCE(ck.key_source_name, src.table_source_name) AS key_source_name,
       COALESCE(ck.key_schema, src.table_schema) AS key_schema,
       COALESCE(ck.key_table, src.table_name) AS key_table,
       COALESCE(ck.key_constraint, pk.constraint_name) AS key_constraint,
       CASE WHEN ck.side = 'TO' THEN 'TARGET' ELSE 'SOURCE' END AS key_of,
       n.target_type AS path_target_type,
       CASE WHEN ck.position IS NULL THEN 'KEY_TABLE' ELSE 'FIRST_HOP' END AS start
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_occurrence_source_table src
    ON src.graph_name = p.graph_name AND src.coordinate = p.coordinate
  LEFT JOIN sql_constraint pk
    ON pk.source_name = src.table_source_name AND pk.table_schema = src.table_schema
   AND pk.table_name = src.table_name AND pk.constraint_type = 'PRIMARY KEY'
  LEFT JOIN graphitron_path_need n ON n.graph_name = p.graph_name AND n.coordinate = p.coordinate
  -- The need's first hop's key. With one need: on its arrival where it is the whole path, or the
  -- source has no primary key; else on its departure, where it is the whole path with no key on its
  -- arrival, where that key is the source's primary key, or where the source has none and no key is
  -- on its arrival. With several: on its departure where that key is the source's primary key.
  LEFT JOIN graphitron_join_path_step_column_key ck
    ON ck.graph_name = n.graph_name AND ck.coordinate = n.coordinate AND ck.target_type = n.target_type
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_first_hop fh
                WHERE fh.graph_name = ck.graph_name AND fh.coordinate = ck.coordinate
                  AND fh.target_type = ck.target_type AND fh.position = ck.position
                  AND CASE WHEN EXISTS (SELECT 1 FROM graphitron_path_need n2
                                         WHERE n2.graph_name = n.graph_name AND n2.coordinate = n.coordinate
                                           AND n2.target_type <> n.target_type)
                           THEN ck.side = 'FROM'
                                AND ck.key_source_name = pk.source_name AND ck.key_schema = pk.table_schema
                                AND ck.key_table = pk.table_name AND ck.key_constraint = pk.constraint_name
                           ELSE ((fh.hops = 1 OR pk.constraint_name IS NULL) AND ck.side = 'TO')
                                OR (ck.side = 'FROM'
                                    AND NOT ((fh.hops = 1 OR pk.constraint_name IS NULL)
                                             AND EXISTS (SELECT 1 FROM graphitron_join_path_step_column_key ct
                                                          WHERE ct.graph_name = ck.graph_name
                                                            AND ct.coordinate = ck.coordinate
                                                            AND ct.target_type = ck.target_type
                                                            AND ct.position = ck.position AND ct.side = 'TO'))
                                    AND (fh.hops = 1 OR pk.constraint_name IS NULL
                                         OR (ck.key_source_name = pk.source_name
                                             AND ck.key_schema = pk.table_schema
                                             AND ck.key_table = pk.table_name
                                             AND ck.key_constraint = pk.constraint_name))) END)
 WHERE p.graph_name = ?1 AND p.start = 'CHILD' AND p.kind <> 'SERVICE'
   AND (EXISTS (SELECT 1 FROM graphitron_field f
                  JOIN graphitron_table_shaped_type dt ON dt.graph_name = f.graph_name AND dt.type_name = f.type_name
                 WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate)
        OR EXISTS (SELECT 1 FROM graphitron_occurrence_nesting ns
                    WHERE ns.graph_name = o.graph_name AND ns.coordinate = o.parent_coordinate))
   -- A nesting under a record handed over is the handed record's, which the handed rule lifts.
   AND src.basis = 'SELECTED'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source os
                    WHERE os.graph_name = src.graph_name AND os.coordinate = src.coordinate
                      AND os.tables = 'MANY')
   -- A path stepping through a routine under a source with no key is keyed by the routine's
   -- arguments, which no column key states: left unstated, held back as KEY.
   AND (ck.coordinate IS NOT NULL OR pk.constraint_name IS NOT NULL
        OR NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                        WHERE sr.graph_name = p.graph_name AND sr.coordinate = p.coordinate))
