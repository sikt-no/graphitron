-- Facet carrier defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for the faceted connections graphitron does not generate facets for. Both
-- arms read the routine-read set of faceted connection producers, and the first the admitted set, each
-- stated by the same EXISTS wherever an arm needs it:
--
-- routine-read: read by a @routine, a root routine read (a ROUTINE producer) or a connection whose
-- path steps through a routine at any position (a graphitron_join_path_step_routine row for its
-- occurrence), since the count and facet sources read through every step of the path.
--
-- admitted: not routine-read, a SELECT producer at the root of Query or under another type, whose
-- element is one table's: a table-bound object or interface (graphitron_tabletype) whose rows no
-- participant is told apart from by its table (graphitron_occurrence_participant recognized by TABLE),
-- which an interface naming a @table of its own over participants on tables of their own is. These are
-- the producers whose facets are generated: the root's and the batched child's, each over a plain or a
-- discriminated table. graphitron_occurrence_facet_reference_entry_defect_rule reads the same set.
--
-- The arms read graphitron_join_path_step_routine, which occurrence-depths writes, so they are raised
-- here, after it.
--
-- A faceted connection that is neither, at the producing field: one over a union, or an interface
-- spanning several tables, its own @table among them or not, or a producer of another kind.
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
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pc.graph_name = ?1
   AND pc.faceted
   AND p.kind <> 'ROUTINE'
   AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                    WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate)
   AND NOT (p.kind = 'SELECT'
            AND (p.start = 'CHILD'
                 OR EXISTS (SELECT 1 FROM graphql_root_operation ro
                             WHERE ro.graph_name = f.graph_name AND ro.type_name = f.type_name
                               AND ro.operation = 'QUERY'))
            AND EXISTS (SELECT 1 FROM graphitron_tabletype tt
                         WHERE tt.graph_name = ft.graph_name AND tt.type_name = ft.target_type_name)
            AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_participant x
                             WHERE x.graph_name = pc.graph_name AND x.coordinate = pc.coordinate
                               AND x.recognized_by = 'TABLE'))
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
