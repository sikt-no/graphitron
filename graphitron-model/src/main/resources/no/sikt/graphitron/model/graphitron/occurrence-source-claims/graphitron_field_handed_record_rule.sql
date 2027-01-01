-- Handed record rule: the rows the occurrence-source-claims stage writes into
-- graphitron_field_handed_record, the tables in the graph's own catalog whose record is the class a
-- field hands back.
SELECT DISTINCT hc.graph_name, hc.type_name, hc.field_name, st.source_name AS table_source_name, st.table_schema, st.table_name
  FROM graphitron_field_handed_class hc
  JOIN store_graph_source gs ON gs.graph_name = hc.graph_name
  JOIN sql_table st ON st.source_name = gs.source_name AND st.record_class_fqn = hc.class_name
   AND st.record_class_fqn <> 'org.jooq.Record'
 WHERE hc.graph_name = ?1
