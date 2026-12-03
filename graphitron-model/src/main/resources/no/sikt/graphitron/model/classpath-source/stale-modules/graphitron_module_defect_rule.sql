-- What the run read for each module, whether that is the module's own output, a classes directory
-- or a jar its build wrote, and the newest class time in it, which the classpath reading stated on
-- the entry's source row. The build directory is a prefix compared by SUBSTRING, since H2 plans a
-- statement holding a LIKE again at every execution.
WITH read (graph_name, coordinate, base_directory, source_name, own, output_modified) AS (
  SELECT m.graph_name, m.coordinate, m.base_directory, e.source_name,
         e.source_name = m.classes_directory
           OR SUBSTRING(e.source_name, 1, CHAR_LENGTH(m.build_directory) + 1) = m.build_directory || '/',
         src.newest_class_modified
    FROM store_graph_module m
    JOIN store_graph_module_entry e
      ON e.graph_name = m.graph_name AND e.coordinate = m.coordinate
    LEFT JOIN store_source src ON src.source_name = e.source_name
   WHERE m.graph_name = ?1
)
-- The module had no output, so the run read a copy installed in a repository.
SELECT r.graph_name, r.source_name, r.coordinate, 'MODULE_NO_OUTPUT' AS code, 'stale-modules' AS stage,
       s.newest_modified AS sources_modified, r.output_modified
  FROM read r
  LEFT JOIN java_source_root s ON s.source_root = r.base_directory || '/src/main/java'
 WHERE r.graph_name = ?1 AND NOT r.own
UNION ALL
-- The module's own output, older than its newest source.
SELECT r.graph_name, r.source_name, r.coordinate, 'MODULE_SOURCES_NEWER', 'stale-modules',
       s.newest_modified, r.output_modified
  FROM read r
  JOIN java_source_root s ON s.source_root = r.base_directory || '/src/main/java'
 WHERE r.graph_name = ?1 AND r.own AND s.newest_modified > r.output_modified
