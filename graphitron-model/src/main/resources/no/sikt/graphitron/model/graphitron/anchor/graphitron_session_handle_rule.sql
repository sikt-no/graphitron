-- The class the graph names as its session handle, where the graph's classpath declares it: the
-- configured name resolved to the one code_graph_class row the graph sees under it. A name nothing on
-- the classpath declares draws no row, and is reported where the class is configured.
SELECT h.graph_name, c.source_name, c.class_name
  FROM store_graph_session_handle h
  JOIN code_graph_class c ON c.graph_name = h.graph_name AND c.class_name = h.handle_class
 WHERE h.graph_name = ?1
