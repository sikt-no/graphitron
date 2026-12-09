-- Facet defect rule: the rows the occurrence-producers stage writes into graphitron_entry_defect.
-- Producers of one connection type filling different facets, at each producing field: the facets
-- record is the type's, so every producer must fill the same one, facet by facet the same name,
-- value type and nullability in the same place. A producer's filter argument and column are its own
-- and not compared. Every producer of a type that has a disagreement is flagged, not those differing
-- from a first one, and so is one that surfaces no facets where its type's facets field asks for
-- them. The detail is the connection type.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'CONNECTION_FACETS_DISAGREE' AS code,
       pc.connection_type_name AS detail,
       'occurrence-producers' AS stage
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pc.graph_name = ?1 AND ((pc.faceted
        AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet pf
                         WHERE pf.graph_name = pc.graph_name AND pf.coordinate = pc.coordinate))
    OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer_connection qc
                WHERE qc.graph_name = pc.graph_name
                  AND qc.connection_type_name = pc.connection_type_name
                  AND qc.coordinate <> pc.coordinate
                  AND (EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet pf
                                 JOIN graphitron_facet_binding pb
                                   ON pb.graph_name = pf.graph_name AND pb.type_name = pf.facet_type_name
                                  AND pb.field_name = pf.facet_name
                                WHERE pf.graph_name = pc.graph_name AND pf.coordinate = pc.coordinate
                                  AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet qf
                                                    JOIN graphitron_facet_binding qb
                                                      ON qb.graph_name = qf.graph_name
                                                     AND qb.type_name = qf.facet_type_name
                                                     AND qb.field_name = qf.facet_name
                                                   WHERE qf.graph_name = qc.graph_name
                                                     AND qf.coordinate = qc.coordinate
                                                     AND qf.position = pf.position
                                                     AND qf.facet_name = pf.facet_name
                                                     AND qb.value_type_name = pb.value_type_name
                                                     AND qb.value_nullable = pb.value_nullable))
                       OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet qf
                                   WHERE qf.graph_name = qc.graph_name AND qf.coordinate = qc.coordinate
                                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet pf
                                                      WHERE pf.graph_name = pc.graph_name
                                                        AND pf.coordinate = pc.coordinate
                                                        AND pf.position = qf.position)))))
UNION ALL
-- A faceted connection graphitron does not generate facets for yet, at the producing field: facets
-- are bucketed by the root Query launcher over the rows of one table, so a faceted child connection,
-- batched over its parents, and one over an interface or a union are refused until then. A root
-- routine's connection is the deferral of its own below.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACETED_CONNECTION_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-producers'
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE pc.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet pf
                WHERE pf.graph_name = pc.graph_name AND pf.coordinate = pc.coordinate)
   AND (NOT EXISTS (SELECT 1 FROM graphql_root_operation ro
                     WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                       AND ro.operation = 'QUERY')
        OR NOT (EXISTS (SELECT 1 FROM graphitron_tabletype tt
                          JOIN graphitron_type t
                            ON t.graph_name = tt.graph_name AND t.type_name = tt.type_name
                         WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name
                           AND t.kind = 'OBJECT')
                OR EXISTS (SELECT 1 FROM graphitron_occurrence_producer rp
                            WHERE rp.graph_name = pc.graph_name AND rp.coordinate = pc.coordinate
                              AND rp.kind = 'ROUTINE')))
UNION ALL
-- A root Query routine's connection surfacing facets, at the producing field: its page reads the
-- routine's call, and the facet counts group over a table's rows, which a routine's call is not, so
-- it is refused until a faceted root connection is rendered from its own query.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACETED_ROUTINE_CONNECTION_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-producers'
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence_producer rp
    ON rp.graph_name = pc.graph_name AND rp.coordinate = pc.coordinate AND rp.kind = 'ROUTINE'
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphql_root_operation ro
    ON ro.graph_name = f.graph_name AND ro.type_name = f.type_name AND ro.operation = 'QUERY'
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE pc.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_occurrence_producer_facet pf
                WHERE pf.graph_name = pc.graph_name AND pf.coordinate = pc.coordinate)
UNION ALL
-- A routine's connection surfacing a facet a @reference binds, at the producing field: the facet's
-- counts join its path onto the connection's table and count distinct rows by its primary key, and a
-- routine's result has none. The detail is the first such facet.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACET_REFERENCE_OVER_ROUTINE_UNSUPPORTED',
       MIN(pf.facet_name),
       'occurrence-producers'
  FROM graphitron_occurrence_producer_facet pf
  JOIN graphitron_facet_binding fb
    ON fb.graph_name = pf.graph_name AND fb.type_name = pf.facet_type_name AND fb.field_name = pf.facet_name
   AND fb.reference_bound
  JOIN graphitron_occurrence_producer rp
    ON rp.graph_name = pf.graph_name AND rp.coordinate = pf.coordinate AND rp.kind = 'ROUTINE'
  JOIN graphitron_occurrence o ON o.graph_name = pf.graph_name AND o.coordinate = pf.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pf.graph_name = ?1
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- An @asFacet field reached through its own arguments by no faceted connection and by no field
-- returning a connection type the author declared, at the @asFacet: its counts would surface
-- nowhere. A field reached and then dropped as a repeated name is reached, the walk's duplicate
-- refusal saying why.
SELECT fb.graph_name,
       fb.source_name,
       fb.source_line,
       fb.source_column,
       'FACET_SURFACED_NOWHERE',
       fb.type_name,
       'occurrence-producers'
  FROM graphitron_facet_binding fb
 WHERE fb.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_field bf
                     JOIN graphitron_occurrence io
                       ON io.graph_name = bf.graph_name AND io.element_coordinate = bf.coordinate
                      AND io.kind = 'INPUT_FIELD'
                     JOIN graphitron_occurrence ao
                       ON ao.graph_name = io.graph_name AND ao.coordinate = io.parent_coordinate
                      AND ao.kind = 'FIELD_ARGUMENT'
                     JOIN graphitron_occurrence_producer_connection pc
                       ON pc.graph_name = ao.graph_name AND pc.coordinate = ao.parent_coordinate
                    WHERE bf.graph_name = fb.graph_name AND bf.type_name = fb.type_name
                      AND bf.field_name = fb.field_name
                      AND pc.faceted)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field bf
                     JOIN graphitron_occurrence io
                       ON io.graph_name = bf.graph_name AND io.element_coordinate = bf.coordinate
                      AND io.kind = 'INPUT_FIELD'
                     JOIN graphitron_occurrence ao
                       ON ao.graph_name = io.graph_name AND ao.coordinate = io.parent_coordinate
                      AND ao.kind = 'FIELD_ARGUMENT'
                     JOIN graphitron_occurrence_producer_connection pc
                       ON pc.graph_name = ao.graph_name AND pc.coordinate = ao.parent_coordinate
                     JOIN graphitron_occurrence po ON po.graph_name = pc.graph_name AND po.coordinate = pc.coordinate
                     JOIN graphitron_field cf ON cf.graph_name = po.graph_name AND cf.coordinate = po.element_coordinate
                    WHERE bf.graph_name = fb.graph_name AND bf.type_name = fb.type_name
                      AND bf.field_name = fb.field_name
                      AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                                       WHERE cc.graph_name = cf.graph_name AND cc.type_name = cf.type_name
                                         AND cc.field_name = cf.field_name))
UNION ALL
-- An @asFacet field no faceted connection reaches, taken by a field returning a connection type the
-- author declared, at the @asFacet: valid, and its counts would surface there once graphitron mints
-- the facets shape onto a declared connection type, which it does not yet.
SELECT fb.graph_name,
       fb.source_name,
       fb.source_line,
       fb.source_column,
       'AUTHORED_CONNECTION_FACET_UNSUPPORTED',
       fb.type_name,
       'occurrence-producers'
  FROM graphitron_facet_binding fb
 WHERE fb.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_field bf
                     JOIN graphitron_occurrence io
                       ON io.graph_name = bf.graph_name AND io.element_coordinate = bf.coordinate
                      AND io.kind = 'INPUT_FIELD'
                     JOIN graphitron_occurrence ao
                       ON ao.graph_name = io.graph_name AND ao.coordinate = io.parent_coordinate
                      AND ao.kind = 'FIELD_ARGUMENT'
                     JOIN graphitron_occurrence_producer_connection pc
                       ON pc.graph_name = ao.graph_name AND pc.coordinate = ao.parent_coordinate
                    WHERE bf.graph_name = fb.graph_name AND bf.type_name = fb.type_name
                      AND bf.field_name = fb.field_name
                      AND pc.faceted)
   AND EXISTS (SELECT 1 FROM graphitron_field bf
                 JOIN graphitron_occurrence io
                   ON io.graph_name = bf.graph_name AND io.element_coordinate = bf.coordinate
                  AND io.kind = 'INPUT_FIELD'
                 JOIN graphitron_occurrence ao
                   ON ao.graph_name = io.graph_name AND ao.coordinate = io.parent_coordinate
                  AND ao.kind = 'FIELD_ARGUMENT'
                 JOIN graphitron_occurrence_producer_connection pc
                   ON pc.graph_name = ao.graph_name AND pc.coordinate = ao.parent_coordinate
                 JOIN graphitron_occurrence po ON po.graph_name = pc.graph_name AND po.coordinate = pc.coordinate
                 JOIN graphitron_field cf ON cf.graph_name = po.graph_name AND cf.coordinate = po.element_coordinate
                WHERE bf.graph_name = fb.graph_name AND bf.type_name = fb.type_name
                  AND bf.field_name = fb.field_name
                  AND NOT EXISTS (SELECT 1 FROM graphitron_connection_carrier cc
                                   WHERE cc.graph_name = cf.graph_name AND cc.type_name = cf.type_name
                                     AND cc.field_name = cf.field_name))
