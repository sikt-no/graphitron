-- What the run read for each module, whether that is the module's own output, a classes directory
-- or a jar its build wrote, and the newest class time in it, which the classpath reading stated on
-- the entry's source row. The build directory is a prefix compared by SUBSTRING, since H2 plans a
-- statement holding a LIKE again at every execution.
-- The module had no output, so the run read a copy installed in a repository; or the module's own
-- output is older than its newest source.
SELECT r.graph_name, r.source_name, r.coordinate,
       CASE WHEN r.own THEN 'MODULE_SOURCES_NEWER' ELSE 'MODULE_NO_OUTPUT' END AS code,
       'stale-modules' AS stage, s.newest_modified AS sources_modified, r.output_modified,
       -- The detail its message quotes: the module, what is old with the two times that say so, and
       -- the command that compiles it.
       CASE WHEN r.own
            THEN r.coordinate || ' was last compiled ' || TO_CHAR(r.output_modified, 'YYYY-MM-DD HH24:MI')
                 || ' but its sources changed ' || TO_CHAR(s.newest_modified, 'YYYY-MM-DD HH24:MI')
            ELSE r.coordinate || ' has no compiled output, so its installed copy'
                 || COALESCE(' from ' || TO_CHAR(r.output_modified, 'YYYY-MM-DD HH24:MI'), '')
                 || ' was read in its place'
       END
       || '; compile it from the reactor root: mvn -pl :'
       || SUBSTRING(r.coordinate, POSITION(':' IN r.coordinate) + 1) || ' compile' AS detail
  FROM (SELECT m.graph_name, m.coordinate, m.base_directory, e.source_name,
               e.source_name = m.classes_directory
                 OR SUBSTRING(e.source_name, 1, CHAR_LENGTH(m.build_directory) + 1) = m.build_directory || '/'
                 AS own,
               src.newest_class_modified AS output_modified
          FROM store_graph_module m
          JOIN store_graph_module_entry e
            ON e.graph_name = m.graph_name AND e.coordinate = m.coordinate
          LEFT JOIN store_source src ON src.source_name = e.source_name
         WHERE m.graph_name = ?1) r
  LEFT JOIN java_source_root s ON s.source_root = r.base_directory || '/src/main/java'
 WHERE r.graph_name = ?1 AND (NOT r.own OR s.newest_modified > r.output_modified)
