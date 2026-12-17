-- Facet carrier defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for the faceted connections graphitron does not generate facets for, those
-- graphitron_occurrence_table_facets holds no row for. A faceted connection outside that set is either
-- routine-read, which the second arm refuses on its own code, or refused by the first. A faceted query
-- root over participants a discriminator tells apart draws the third arm's code alone, whatever the
-- other two say of it.
--
-- Routine-read is its two stored tests, each read where an arm needs it: a root routine read (a
-- ROUTINE producer), or a connection whose path steps through a routine at any position (a
-- graphitron_join_path_step_routine row for its occurrence), since the count and facet sources read
-- through every step of the path.
--
-- The arms read graphitron_join_path_step_routine and graphitron_occurrence_table_facets, which
-- occurrence-depths writes, so they are raised here, after it.
--
-- A faceted connection that is neither, at the producing field: one over a union, or an interface
-- spanning several tables, its own @table among them or not, or a producer of another kind; a
-- discriminated query root draws the third arm's code instead.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACETED_CONNECTION_UNSUPPORTED' AS code,
       CAST(NULL AS VARCHAR) AS detail,
       'occurrence-depth-defects' AS stage
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence_producer p ON p.graph_name = pc.graph_name AND p.coordinate = pc.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pc.graph_name = ?1
   AND pc.faceted
   AND p.kind <> 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                    WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_table_facets tf
                    WHERE tf.graph_name = pc.graph_name AND tf.coordinate = pc.coordinate)
   AND NOT (p.start = 'ROOT'
            AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant op
                         WHERE op.graph_name = pc.graph_name AND op.coordinate = pc.coordinate
                           AND op.recognized_by = 'DISCRIMINATOR'))
UNION ALL
-- A routine-read faceted connection, at the producing field, root or child: its page reads the
-- routine's call, a root's directly and a child's through the step its path takes, and the facet
-- counts group over rows a statement reads off a table, which no facet arm renders through a call yet.
-- It draws this code alone, whatever its element.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACETED_ROUTINE_CONNECTION_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence_producer p ON p.graph_name = pc.graph_name AND p.coordinate = pc.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pc.graph_name = ?1
   AND pc.faceted
   AND (p.kind = 'ROUTINE'
        OR EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                    WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate))
UNION ALL
-- A faceted query root over an interface a discriminator tells its participants apart in, on its
-- table or on tables of their own, at the producing field: its page reads the shared table and looks
-- each participant on a table of its own up after it, and the facet counts are not grouped over that
-- page yet.
SELECT DISTINCT pc.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'FACETED_DISCRIMINATED_ROOT_UNSUPPORTED',
       CAST(NULL AS VARCHAR),
       'occurrence-depth-defects'
  FROM graphitron_occurrence_producer_connection pc
  JOIN graphitron_occurrence_producer p ON p.graph_name = pc.graph_name AND p.coordinate = pc.coordinate
  JOIN graphitron_occurrence o ON o.graph_name = pc.graph_name AND o.coordinate = pc.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pc.graph_name = ?1
   AND pc.faceted
   AND p.start = 'ROOT'
   AND p.kind <> 'ROUTINE'
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_participant op
                WHERE op.graph_name = pc.graph_name AND op.coordinate = pc.coordinate
                  AND op.recognized_by = 'DISCRIMINATOR')
