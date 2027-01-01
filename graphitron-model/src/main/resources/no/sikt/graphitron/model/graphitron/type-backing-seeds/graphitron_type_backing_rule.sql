-- What a producer grounds, two axes: the class a resolved @service method delivers, or the class an
-- @externalField method's Field carries, backs the field's type, and the data element a service's
-- object passes through to as well, and the class a parameter takes
-- backs the type of the argument feeding it, the parameter's own name unless the reference's
-- argMapping redirects it to another argument. A parameter an argMapping path feeds from inside an
-- argument takes what the path reaches, not the argument, so it backs nothing here. Objects and
-- input objects only. Every row is at depth 0, the seeds
-- graphitron_type_backing_accessor_rule steps from, beside the class a table-bound type's jOOQ record
-- is. The arms are a UNION, one row however many producers ground one type and class.
-- A table-bound type is backed by its table's record class, unless that is the generic record.
SELECT b.graph_name,
       b.type_name,
       t.record_class_fqn AS class_name,
       'BOUND_TABLE' AS declared_via, 0 AS depth
  FROM graphitron_tabletype b
  JOIN sql_table t
    ON t.source_name = b.table_source_name AND t.table_schema = b.table_schema
   AND t.table_name = b.table_name
 WHERE b.graph_name = ?1 AND (t.record_class_fqn <> 'org.jooq.Record')
UNION
SELECT s.graph_name, f.named_type,
       CASE WHEN s.directive_name = 'service' THEN m.result_element_class
            ELSE m.result_first_argument_class END,
       'PRODUCER', 0
  FROM graphitron_code_reference s
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = s.graph_name AND rs.coordinate = s.coordinate
   AND rs.directive_name = s.directive_name AND rs.ordinal = s.ordinal AND rs.owner = s.owner
  JOIN code_method m
    ON m.source_name = rs.source_name AND m.class_name = rs.class_name
   AND m.method_name = rs.method_name AND m.descriptor = rs.descriptor
  JOIN graphql_field f
    ON f.graph_name = s.graph_name AND f.type_name = s.type_name AND f.field_name = s.field_name
  JOIN graphql_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type
   AND t.kind IN ('OBJECT', 'INPUT_OBJECT')
 WHERE s.graph_name = ?1 AND ((s.directive_name = 'service' AND m.result_element_class IS NOT NULL)
    OR (s.directive_name = 'externalField' AND m.result_first_argument_class IS NOT NULL))
UNION
-- A payload the service's object passes through to its one data field: the class backs the data
-- element too, the type its fields are read off, as the generator binds it. The payload and its
-- candidate fields are graphitron_payload_data_field's OBJECT rows; the data field is a payload's
-- one such field, and the object passes through where the class has no member the data field's
-- bound name finds, nor a getter of that name taking parameters, which graphitron_field_getter reads
-- the field by; a record component's overload comes with its component, a member.
SELECT s.graph_name, d.target_type_name, m.result_element_class, 'PRODUCER', 0
  FROM graphitron_code_reference s
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = s.graph_name AND rs.coordinate = s.coordinate
   AND rs.directive_name = s.directive_name AND rs.ordinal = s.ordinal AND rs.owner = s.owner
  JOIN code_method m
    ON m.source_name = rs.source_name AND m.class_name = rs.class_name
   AND m.method_name = rs.method_name AND m.descriptor = rs.descriptor
  JOIN graphitron_field_target pf
    ON pf.graph_name = s.graph_name AND pf.type_name = s.type_name AND pf.field_name = s.field_name
   AND pf.wrapper_type_name IS NULL
  JOIN graphitron_payload_data_field o
    ON o.graph_name = pf.graph_name AND o.type_name = pf.target_type_name AND o.kind = 'OBJECT'
  JOIN graphitron_field_target d
    ON d.graph_name = o.graph_name AND d.type_name = o.type_name AND d.field_name = o.field_name
  JOIN graphitron_field df
    ON df.graph_name = d.graph_name AND df.type_name = d.type_name AND df.field_name = d.field_name
 WHERE s.graph_name = ?1 AND (s.directive_name = 'service' AND m.result_element_class IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_payload_data_field o2
                    WHERE o2.graph_name = o.graph_name AND o2.type_name = o.type_name
                      AND o2.kind = 'OBJECT' AND o2.field_name <> o.field_name)
   -- The errors a producer's catch fills are no data element, and no class it returns is an error's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application er
                    WHERE er.graph_name = d.graph_name AND er.coordinate = d.target_type_name
                      AND er.directive_name = 'error')
   -- The class the graph resolves the name to, as graphitron_type_backing_accessor_rule reads it.
   AND NOT EXISTS (SELECT 1 FROM code_classpath_class v
                     JOIN code_read_slot sl
                       ON sl.source_name = v.source_name AND sl.class_name = v.class_name
                      AND sl.slot_name = df.bound_name
                    WHERE v.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND v.class_name = m.result_element_class)
   AND NOT EXISTS (SELECT 1 FROM code_classpath_class v
                     JOIN code_method gm
                       ON gm.source_name = v.source_name AND gm.class_name = v.class_name AND NOT gm.is_static
                     JOIN code_method_parameter gp
                       ON gp.source_name = gm.source_name AND gp.class_name = gm.class_name
                      AND gp.method_name = gm.method_name AND gp.descriptor = gm.descriptor
                    WHERE v.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND v.class_name = m.result_element_class
                      AND CHAR_LENGTH(df.bound_name) > 0
                      AND (gm.method_name = 'get' || UPPER(LEFT(df.bound_name, 1)) || SUBSTRING(df.bound_name, 2)
                           OR gm.method_name = 'is' || UPPER(LEFT(df.bound_name, 1)) || SUBSTRING(df.bound_name, 2)
                              AND gm.result_type IN ('boolean', 'java.lang.Boolean'))
                      AND NOT EXISTS (SELECT 1 FROM code_read_slot c
                                       WHERE c.source_name = gm.source_name AND c.class_name = gm.class_name
                                         AND c.origin = 'RECORD_COMPONENT')))
UNION
SELECT s.graph_name, a.named_type, mp.element_class, 'PRODUCER', 0
  FROM graphitron_code_reference s
  JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = s.graph_name AND rs.coordinate = s.coordinate
   AND rs.directive_name = s.directive_name AND rs.ordinal = s.ordinal AND rs.owner = s.owner
  JOIN code_method_parameter mp
    ON mp.source_name = rs.source_name AND mp.class_name = rs.class_name
   AND mp.method_name = rs.method_name AND mp.descriptor = rs.descriptor
  -- The @service mapping written on this reference, if one names the parameter. Keyed to the
  -- reference the mapping is a field of rather than to the coordinate, so another directive's
  -- mapping on the same field redirects nothing here.
  LEFT JOIN (SELECT ms.graph_name, ms.coordinate, ms.directive_name, ms.ordinal, ms.owner,
                    p.target_kind, p.target_name, p.root_name, p.head_path
               FROM graphitron_ast_argmapping_pair_entry p
               JOIN graphitron_argmapping_site ms
                 ON ms.graph_name = p.graph_name AND ms.source_name = p.source_name
                AND ms.source_line = p.source_line AND ms.source_column = p.source_column
              WHERE ms.directive_name = 'service') am
    ON am.graph_name = s.graph_name AND am.coordinate = s.coordinate
   AND am.directive_name = s.directive_name AND am.ordinal = s.ordinal AND am.owner = s.owner
   AND am.target_name = mp.parameter_name AND am.target_kind = 'NAME'
  JOIN graphql_argument a
    ON a.graph_name = s.graph_name AND a.type_name = s.type_name
   AND a.field_name = s.field_name
   AND a.argument_name = COALESCE(am.root_name, mp.parameter_name)
  JOIN graphql_type t
    ON t.graph_name = a.graph_name AND t.type_name = a.named_type
   AND t.kind IN ('OBJECT', 'INPUT_OBJECT')
 WHERE s.graph_name = ?1 AND (s.directive_name IN ('service', 'externalField')
   AND am.head_path IS NULL
   AND mp.parameter_name IS NOT NULL
   AND mp.element_class IS NOT NULL)
