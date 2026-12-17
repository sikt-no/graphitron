-- Facet carrier defect rule: the rows the occurrence-depth-defects stage writes into
-- graphitron_entry_defect for the faceted connections graphitron does not generate facets for, those
-- graphitron_occurrence_table_facets holds no row for. A faceted connection outside that set is either
-- a child read through a routine, which the second arm refuses on its own code, or refused by the
-- first. The two arms partition it on the producer's start and its path, each stating its own scope.
--
-- A child read through a routine is a connection produced below the root (graphitron_occurrence_producer
-- start CHILD) whose path steps through a routine at any position (a graphitron_join_path_step_routine
-- row for its occurrence), since the count and facet sources read through every step of the path. A
-- root routine read's facets are generated, and it is in the set.
--
-- The arms read graphitron_join_path_step_routine and graphitron_occurrence_table_facets, which
-- occurrence-depths writes, so they are raised here, after it.
--
-- A faceted connection that is neither, at the producing field: one over a union, or an interface
-- spanning several tables, its own @table among them or not, or a producer of another kind; at the
-- root whatever its path, below it where its path steps through no routine.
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_table_facets tf
                    WHERE tf.graph_name = pc.graph_name AND tf.coordinate = pc.coordinate)
   AND NOT (p.start = 'CHILD'
            AND EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                         WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate))
UNION ALL
-- A faceted connection below the root whose path steps through a routine, at the producing field: each
-- parent's page reads the routine's call through the step its path takes, and the per-parent facet
-- counts group over rows a statement reads off a table, which no batched facet arm renders through a
-- call yet. It draws this code alone, whatever its element.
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
   AND p.start = 'CHILD'
   AND EXISTS (SELECT 1 FROM graphitron_join_path_step_routine sr
                WHERE sr.graph_name = pc.graph_name AND sr.coordinate = pc.coordinate)
