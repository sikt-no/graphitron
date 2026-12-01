-- Column tenant slot rule: the slots a column binding carries, the rows the occurrence-tenants stage
-- reads and writes into graphitron_occurrence_tenant_slot, with how each value is present, and into its
-- subtype graphitron_occurrence_tenant_slot_column. For example Mutation.rateFilms(input.filmId:),
-- bound to film_rating.film_id where film_id is the tenant column.
-- An argument or input field bound to the tenant column of the table it lands on: under a @service
-- call, an input field of an input object built into a jOOQ record of that table; under a root read,
-- any one its predicate lands on, its own table's or one a @reference reaches, as the walk routes on
-- the tenant column wherever a filter lands. One slot per table an occurrence lands on.
SELECT DISTINCT oc.graph_name,
       c.coordinate AS producer_coordinate,
       oc.coordinate || ' ' || oc.bound || ' column' AS slot,
       'COLUMN' AS kind,
       oc.coordinate,
       CAST(NULL AS INT) AS key_position,
       oc.bound
  FROM graphitron_occurrence_column oc
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
   AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
  JOIN graphitron_occurrence o
    ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate AND o.kind = 'INPUT_FIELD'
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate
   AND bc.record_source_name = oc.table_source_name AND bc.record_schema = oc.table_schema
   AND bc.record_table = oc.table_name
  JOIN graphitron_occurrence_call c
    ON c.graph_name = o.graph_name AND c.coordinate = o.field_coordinate AND c.call_kind = 'SERVICE'
   AND c.call = 'producer'
 WHERE oc.graph_name = ?1
UNION ALL
SELECT oc.graph_name, p.coordinate, oc.coordinate || ' ' || oc.bound || ' column', 'COLUMN', oc.coordinate,
       CAST(NULL AS INT), oc.bound
  FROM graphitron_occurrence_column oc
  JOIN graphitron_tenant_column tc
    ON tc.graph_name = oc.graph_name AND tc.source_name = oc.table_source_name
   AND tc.table_schema = oc.table_schema AND tc.table_name = oc.table_name AND tc.column_name = oc.column_name
  JOIN graphitron_occurrence o
    ON o.graph_name = oc.graph_name AND o.coordinate = oc.coordinate
   AND o.kind IN ('FIELD_ARGUMENT', 'INPUT_FIELD')
  JOIN graphitron_occurrence_producer p
    ON p.graph_name = o.graph_name AND p.coordinate = o.field_coordinate AND p.start = 'ROOT'
   AND p.kind IN ('SELECT', 'LOOKUP')
 WHERE oc.graph_name = ?1
