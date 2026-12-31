-- The shape of a write the fetchers stage judges, a @mutation's or a @routine's, from its field, its
-- arguments and what it returns, against the producers this stage writes.
-- An argument of a @mutation write that is no input object, at the argument: the write's values come
-- from one input object, or a list of them, and a scalar or an enum binds no row. The detail is the
-- argument.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_INPUT_NOT_ONE_OBJECT' AS code, a.argument_name AS detail, 'fetchers' AS stage
  FROM graphql_directive_application mu
  JOIN graphitron_ast_mutation_entry me
    ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
   AND me.source_line = mu.source_line AND me.source_column = mu.source_column
  JOIN graphitron_field f ON f.graph_name = mu.graph_name AND f.coordinate = mu.coordinate
  JOIN graphitron_argument a
    ON a.graph_name = f.graph_name AND a.type_name = f.type_name AND a.field_name = f.field_name
  JOIN graphql_ast_element_entry el ON el.graph_name = a.graph_name AND el.coordinate = a.coordinate
 WHERE mu.graph_name = ?1 AND mu.directive_name = 'mutation'
   AND me.operation IN ('INSERT', 'UPDATE', 'DELETE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = a.graph_name AND t.type_name = a.named_type
                      AND t.kind = 'INPUT_OBJECT')
UNION ALL
-- A @mutation write with no argument, or with more than one input object argument, at its @mutation:
-- the write takes the rows it writes from one input object argument, so with none it has nothing to
-- write and with several nothing says which is the row. The detail is how many input object
-- arguments the field takes.
SELECT n.graph_name, n.source_name, n.source_line, n.source_column,
       'WRITE_INPUT_NOT_ONE_OBJECT', CAST(n.objects AS VARCHAR), 'fetchers'
  FROM (SELECT mu.graph_name, mu.source_name, mu.source_line, mu.source_column,
               (SELECT COUNT(*) FROM graphitron_argument a
                  JOIN graphitron_type t
                    ON t.graph_name = a.graph_name AND t.type_name = a.named_type AND t.kind = 'INPUT_OBJECT'
                 WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                   AND a.field_name = f.field_name) AS objects,
               (SELECT COUNT(*) FROM graphitron_argument a
                 WHERE a.graph_name = f.graph_name AND a.type_name = f.type_name
                   AND a.field_name = f.field_name) AS arguments
          FROM graphql_directive_application mu
          JOIN graphitron_ast_mutation_entry me
            ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
           AND me.source_line = mu.source_line AND me.source_column = mu.source_column
          JOIN graphitron_field f ON f.graph_name = mu.graph_name AND f.coordinate = mu.coordinate
         WHERE mu.graph_name = ?1 AND mu.directive_name = 'mutation'
           AND me.operation IN ('INSERT', 'UPDATE', 'DELETE')) n
 WHERE n.arguments = 0 OR n.objects > 1
UNION ALL
-- A @condition on an argument of a @mutation write, at the @condition: the write's argument holds the
-- rows it writes, or for an update or a delete the keys it matches them by, and a condition narrows
-- no statement there. A routine-headed write's arm is the anchor stage's root field rule's.
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE', 'condition', 'fetchers'
  FROM graphql_directive_application dc
  JOIN graphitron_argument a ON a.graph_name = dc.graph_name AND a.coordinate = dc.coordinate
  JOIN graphitron_field f
    ON f.graph_name = a.graph_name AND f.type_name = a.type_name AND f.field_name = a.field_name
  JOIN graphql_directive_application mu
    ON mu.graph_name = f.graph_name AND mu.coordinate = f.coordinate AND mu.directive_name = 'mutation'
  JOIN graphitron_ast_mutation_entry me
    ON me.graph_name = mu.graph_name AND me.source_name = mu.source_name
   AND me.source_line = mu.source_line AND me.source_column = mu.source_column
 WHERE dc.graph_name = ?1 AND dc.directive_name = 'condition'
   AND me.operation IN ('INSERT', 'UPDATE', 'DELETE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer p
                    WHERE p.graph_name = f.graph_name AND p.type_name = f.type_name
                      AND p.field_name = f.field_name AND p.kind = 'ROUTINE')
UNION ALL
-- A write declaring no table, at its @mutation: it names none with @mutation(table:) and the type it
-- returns carries no @table, so nothing says what it writes. A field of a payload it returns bound to
-- a table declares nothing about the write. A @table or a @mutation(table:) naming a table the catalog lacks is the spelled
-- tables stage's, and tables that disagree WRITE_TABLES_DISAGREE. A graph captured with no catalog has
-- said nothing about any table.
SELECT da.graph_name, da.source_name, da.source_line, da.source_column,
       'WRITE_WITHOUT_TABLE', CAST(NULL AS VARCHAR), 'fetchers'
  FROM graphitron_directive_application_authored da
  JOIN graphitron_ast_mutation_entry m
    ON m.graph_name = da.graph_name AND m.source_name = da.source_name
   AND m.source_line = da.source_line AND m.source_column = da.source_column
  JOIN graphitron_field f
    ON f.graph_name = da.graph_name AND f.coordinate = da.coordinate
  JOIN graphitron_producer p
    ON p.graph_name = f.graph_name AND p.type_name = f.type_name AND p.field_name = f.field_name
 WHERE da.graph_name = ?1 AND da.directive_name = 'mutation'
   AND p.kind IN ('INSERT', 'UPDATE', 'DELETE') AND m.table_ref IS NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_producer_write w
                    WHERE w.graph_name = p.graph_name AND w.type_name = p.type_name
                      AND w.field_name = p.field_name)
   AND NOT EXISTS (SELECT 1 FROM graphql_directive_application t
                    WHERE t.graph_name = f.graph_name AND t.coordinate = f.named_type
                      AND t.directive_name = 'table')
   AND EXISTS (SELECT 1 FROM sql_table st
                WHERE st.source_name IN (SELECT g.source_name FROM store_graph_source g
                                          WHERE g.graph_name = ?1))
UNION ALL
-- A write returning what it cannot answer with, at the field: a scalar other than ID or an enum; an
-- interface or a union is POLYMORPHIC_RETURN_UNSUPPORTED's. A write answers with the keys of the rows it wrote: an
-- id encoded from them, the @table type re-read by them, or an object whose field re-reads them. A
-- routine write encodes no id from them, so an ID is refused there too. The detail is the returned type.
SELECT el.graph_name, el.source_name, el.source_line, el.source_column,
       'WRITE_RETURN_UNSUPPORTED', f.named_type, 'fetchers'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1
   -- A name no table-valued function answers is the path element's to refuse.
   AND (EXISTS (SELECT 1 FROM graphitron_producer_routine pr
                 WHERE pr.graph_name = p.graph_name AND pr.type_name = p.type_name AND pr.field_name = p.field_name)
        OR (p.kind IN ('INSERT', 'UPDATE', 'DELETE') AND f.named_type <> 'ID'))
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = f.graph_name AND b.type_name = f.named_type)
   AND NOT EXISTS (SELECT 1 FROM graphitron_type t
                    WHERE t.graph_name = f.graph_name AND t.type_name = f.named_type
                      AND t.kind IN ('OBJECT', 'INTERFACE', 'UNION'))
   -- A connection's return is CONNECTION_RETURN's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_field_target ft
                    WHERE ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                      AND ft.field_name = f.field_name AND ft.wrapper_type_name IS NOT NULL)
UNION ALL
-- A @condition on a @mutation write's own field, at the @condition: the statement is the write, and a
-- condition narrows no statement there. A routine-headed write's arm is the anchor stage's root field
-- rule's.
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'READ_SURFACE_ON_WRITE', 'condition', 'fetchers'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphql_directive_application dc
    ON dc.graph_name = f.graph_name AND dc.coordinate = f.coordinate AND dc.directive_name = 'condition'
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
UNION ALL
-- A read directive on a field of the object a write returns, or on an argument of one, at the
-- directive: a field of a write's payload re-reads the rows the write handed back by their keys, or
-- carries its errors, so a condition, an order, a lookup key, an external field or a service of its
-- own states a read the payload does not make, and neither does a @routine write's payload call another
-- routine, where a @mutation's re-read steps through one. A @splitQuery there is only redundant, and warned of.
-- The detail is the directive.
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'WRITE_DATA_FIELD_DIRECTIVE', dc.directive_name, 'fetchers'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field df ON df.graph_name = t.graph_name AND df.type_name = t.type_name
  JOIN graphql_directive_application dc
    ON dc.graph_name = df.graph_name AND dc.coordinate = df.coordinate
   AND (dc.directive_name IN ('condition', 'defaultOrder', 'orderBy', 'lookupKey', 'externalField', 'service')
        OR dc.directive_name = 'routine' AND p.kind = 'ROUTINE')
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
UNION ALL
-- The same on an argument of such a field, at the directive.
SELECT dc.graph_name, dc.source_name, dc.source_line, dc.source_column,
       'WRITE_DATA_FIELD_DIRECTIVE', dc.directive_name, 'fetchers'
  FROM graphitron_producer p
  JOIN graphql_root_operation ro
    ON ro.graph_name = p.graph_name AND ro.type_name = p.type_name AND ro.operation = 'MUTATION'
  JOIN graphitron_field f
    ON f.graph_name = p.graph_name AND f.type_name = p.type_name AND f.field_name = p.field_name
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'OBJECT'
  JOIN graphitron_field df ON df.graph_name = t.graph_name AND df.type_name = t.type_name
  JOIN graphitron_argument a
    ON a.graph_name = df.graph_name AND a.type_name = df.type_name AND a.field_name = df.field_name
  JOIN graphql_directive_application dc
    ON dc.graph_name = a.graph_name AND dc.coordinate = a.coordinate
   AND dc.directive_name IN ('condition', 'defaultOrder', 'orderBy', 'lookupKey', 'externalField', 'service')
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = t.graph_name AND b.type_name = t.type_name)
