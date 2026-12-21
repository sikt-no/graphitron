-- Occurrence-producers stage's entry-defect rule: the rows the occurrence-producers stage writes into graphitron_entry_defect.
-- The occurrence-producers stage's defects: a root @routine's parameter nothing fills, at the
-- @routine, once per routine, the detail the first such parameter. A parameter an argMapping entry
-- names is the entry's to judge, where it lands nowhere.
-- A service's or a root routine's parameter nothing binds or two fills bind, at the reference the
-- directive the call came from names its method by, or the directive where it names none: once per
-- written directive and code, the detail the first such parameter.
SELECT d.graph_name,
       COALESCE(r.source_name, da.source_name) AS source_name,
       COALESCE(r.source_line, da.source_line) AS source_line,
       COALESCE(r.source_column, da.source_column) AS source_column,
       d.code,
       -- The first such parameter, or where none carries a name, the class compiled without them.
       CASE WHEN d.code = 'PARAMETER_NAMES_MISSING' THEN MIN(cm.method_class_name) ELSE MIN(d.parameter_name) END AS detail,
       'occurrence-producers' AS stage
  FROM graphitron_occurrence_call_parameter_defect d
  JOIN graphitron_occurrence_call oc
    ON oc.graph_name = d.graph_name AND oc.coordinate = d.coordinate AND oc.call = d.call
  LEFT JOIN graphitron_occurrence_call_method cm
    ON cm.graph_name = d.graph_name AND cm.coordinate = d.coordinate AND cm.call = d.call
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = oc.graph_name AND da.coordinate = oc.application_coordinate
   AND da.directive_name = oc.application_directive AND da.ordinal = oc.application_ordinal
  -- The call's reference where it resolved, read where it was written.
  LEFT JOIN graphitron_code_reference_resolution rs
    ON rs.graph_name = oc.graph_name AND rs.coordinate = oc.application_coordinate
   AND rs.directive_name = oc.application_directive AND rs.ordinal = oc.application_ordinal
   AND rs.owner = oc.application_directive
  LEFT JOIN graphitron_code_reference r
    ON r.graph_name = rs.graph_name AND r.coordinate = rs.coordinate
   AND r.directive_name = rs.directive_name AND r.ordinal = rs.ordinal AND r.owner = rs.owner
 WHERE d.graph_name = ?1 AND d.call_kind IN ('SERVICE', 'ROUTINE') AND COALESCE(r.source_name, da.source_name) IS NOT NULL
 GROUP BY d.graph_name, COALESCE(r.source_name, da.source_name), COALESCE(r.source_line, da.source_line),
          COALESCE(r.source_column, da.source_column), d.code
UNION ALL
-- A re-read of what a delete removed, at the field that would re-read it: a field under the object
-- type a delete returns re-reading its rows by key, or the delete's own field returning a @table
-- type. The rows are gone once the delete runs; what it hands back is their keys.
SELECT DISTINCT pp.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'REREAD_OF_DELETED_ROWS',
       CAST(NULL AS VARCHAR),
       'occurrence-producers'
  FROM graphitron_occurrence_producer pp
  JOIN graphitron_occurrence o
    ON o.graph_name = pp.graph_name AND o.parent_coordinate = pp.coordinate
  JOIN graphitron_occurrence_producer cp
    ON cp.graph_name = o.graph_name AND cp.coordinate = o.coordinate
  JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE pp.graph_name = ?1 AND pp.kind = 'DELETE' AND cp.start = 'CHILD' AND cp.kind IN ('SELECT', 'LOOKUP')
   AND EXISTS (SELECT 1 FROM graphitron_field f
                 JOIN graphitron_field_target ft
                   ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name
                  AND ft.field_name = f.field_name
                 JOIN graphitron_tabletype b
                   ON b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name
                WHERE f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate)
UNION ALL
-- An insert, an update or a delete returning an interface or a union, bare, in a list or as a
-- connection's node, at the field: the write hands back the keys of its rows on one table, and
-- telling several types' rows apart off them is not generated yet, as off a routine's result. An
-- interface bound to the write's table, told apart by a discriminator, is re-read off that table and
-- is not this. The detail is the type returned.
SELECT p.graph_name, el.source_name, el.source_line, el.source_column,
       'POLYMORPHIC_RETURN_UNSUPPORTED', ft.target_type_name, 'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence o ON o.graph_name = p.graph_name AND o.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = o.graph_name AND f.coordinate = o.element_coordinate
  JOIN graphitron_field_target ft
    ON ft.graph_name = f.graph_name AND ft.type_name = f.type_name AND ft.field_name = f.field_name
  JOIN graphitron_type t
    ON t.graph_name = ft.graph_name AND t.type_name = ft.target_type_name AND t.kind IN ('INTERFACE', 'UNION')
  JOIN graphql_ast_element_entry el ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind IN ('INSERT', 'UPDATE', 'DELETE')
   AND NOT EXISTS (SELECT 1 FROM graphitron_table_shaped_type b
                    WHERE b.graph_name = ft.graph_name AND b.type_name = ft.target_type_name)
UNION ALL
-- An input object reached again inside itself under a class a call builds, at the input field that
-- reaches it again: the occurrences stop there, so building the class would drop the nested value
-- rather than build it. The detail is the input type.
SELECT DISTINCT it.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'INPUT_CYCLE_EXPANDED',
       it.type_name,
       'occurrence-producers'
  FROM graphitron_occurrence_input_type it
  JOIN graphitron_occurrence_chain ch
    ON ch.graph_name = it.graph_name AND ch.coordinate = it.coordinate AND ch.type_name = it.type_name
  JOIN graphitron_occurrence o ON o.graph_name = it.graph_name AND o.coordinate = it.coordinate
  JOIN graphitron_occurrence_built_class bc
    ON bc.graph_name = o.graph_name AND bc.coordinate = o.parent_coordinate AND bc.stated_by = 'SERVICE'
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE it.graph_name = ?1 AND it.type_kind = 'INPUT_OBJECT'
UNION ALL
-- A GraphQL enum value a service or root routine parameter takes as a constant of a Java enum that
-- declares none of its name, at the parameter's field: the value is handed Enum.valueOf of its
-- bound name, its @field(name:) or else its own, which throws. The declared parameter states that
-- it takes the value so and the class it takes, for a service from the method parameter and for a
-- routine where the parameter's class is an enum the graph read. Judged only where the graph read
-- the enum class and it declares constants, so a class the census did not read flags nothing. The
-- detail is the first such value, by coordinate.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'ENUM_CONSTANT_MISSING',
       MIN(v.coordinate),
       'occurrence-producers'
  FROM graphitron_occurrence_binding_parameter cp
  JOIN graphitron_occurrence_call_declared_parameter_class dp
    ON dp.graph_name = cp.graph_name AND dp.coordinate = cp.call_coordinate AND dp.call = cp.call
   AND dp.position = cp.position
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = cp.graph_name AND it.coordinate = cp.coordinate AND it.type_kind = 'ENUM'
  JOIN graphitron_enum_value v ON v.graph_name = it.graph_name AND v.type_name = it.type_name
  JOIN graphitron_occurrence co ON co.graph_name = cp.graph_name AND co.coordinate = cp.call_coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = co.graph_name AND el.coordinate = co.element_coordinate
 WHERE cp.graph_name = ?1 AND cp.call_kind IN ('SERVICE', 'ROUTINE')
   -- Taken as a constant of its class, as the declaration states.
   AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_declared_parameter de
                WHERE de.graph_name = dp.graph_name AND de.coordinate = dp.coordinate AND de.call = dp.call
                  AND de.position = dp.position AND de.extraction = 'ENUM_VALUE_OF')
   AND EXISTS (SELECT 1 FROM code_classpath_class g
                 JOIN code_enum_constant k0 ON k0.source_name = g.source_name AND k0.class_name = g.class_name
                WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1)
                  AND g.class_name = dp.element_class
                  AND NOT EXISTS (SELECT 1 FROM code_enum_constant k
                                   WHERE k.source_name = g.source_name AND k.class_name = g.class_name
                                     AND k.constant_name = v.runtime_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- The same at an input member a service's input object takes as a Java enum, at the input field.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'ENUM_CONSTANT_MISSING',
       MIN(v.coordinate),
       'occurrence-producers'
  FROM graphitron_occurrence_binding_member m
  JOIN code_write_slot ws
    ON ws.source_name = m.slot_source_name AND ws.class_name = m.class_name
   AND ws.method_name = m.slot_method_name AND ws.descriptor = m.slot_descriptor
   AND ws.position = m.slot_position
  JOIN graphitron_occurrence o ON o.graph_name = m.graph_name AND o.coordinate = m.coordinate
  JOIN graphitron_occurrence_input_type it
    ON it.graph_name = o.graph_name AND it.coordinate = o.coordinate AND it.type_kind = 'ENUM'
  JOIN graphitron_enum_value v ON v.graph_name = it.graph_name AND v.type_name = it.type_name
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE m.graph_name = ?1 AND m.stated_by = 'SERVICE'
   AND EXISTS (SELECT 1 FROM code_classpath_class g
                 JOIN code_enum_constant k0 ON k0.source_name = g.source_name AND k0.class_name = g.class_name
                WHERE g.classpath_id = (SELECT classpath_id FROM code_graph_classpath WHERE graph_name = ?1) AND g.class_name = COALESCE(ws.element_class, ws.erased_class)
                  AND NOT EXISTS (SELECT 1 FROM code_enum_constant k
                                   WHERE k.source_name = g.source_name AND k.class_name = g.class_name
                                     AND k.constant_name = v.runtime_name))
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A node fetcher with no argument it decodes, at the field's declaration: a query-root field
-- returning the Node interface decodes its argument named id, or ids where it returns a list (Alf,
-- 2026-11-19), and this one has none, so no id reaches it. A field with a @service is a service,
-- and runs what the service returns.
SELECT p.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'NODE_FETCHER_WITHOUT_ID',
       CASE WHEN f.is_list THEN 'ids' ELSE 'id' END,
       'occurrence-producers'
  FROM graphitron_occurrence_producer p
  JOIN graphitron_occurrence fo ON fo.graph_name = p.graph_name AND fo.coordinate = p.coordinate
  JOIN graphitron_field f ON f.graph_name = fo.graph_name AND f.coordinate = fo.element_coordinate
  JOIN graphitron_type t
    ON t.graph_name = f.graph_name AND t.type_name = f.named_type AND t.kind = 'INTERFACE'
  JOIN graphql_ast_element_entry el
    ON el.graph_name = f.graph_name AND el.coordinate = f.coordinate
 WHERE p.graph_name = ?1 AND p.kind = 'LOOKUP' AND p.start = 'ROOT' AND f.named_type = 'Node'
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer_node pn
                    WHERE pn.graph_name = p.graph_name AND pn.coordinate = p.coordinate)
UNION ALL
-- A name on a root @routine's argMapping entry that no IN parameter of the routine carries, at the
-- mapping: the routine the producer calls, its parameters by the generated method's names, which
-- argMapping binds by. Judged here rather than with the other mappings' names, the routine being
-- resolved after the pairs are. Silent where the generated method was compiled without parameter
-- names. Once per mapping, the detail the first such name.
SELECT pe.graph_name,
       pe.source_name,
       pe.source_line,
       pe.source_column,
       'ARGMAPPING_PARAMETER_UNKNOWN',
       MIN(pe.target_name),
       'occurrence-producers'
  FROM graphitron_occurrence_call oc
  JOIN graphitron_occurrence_producer_routine pr
    ON pr.graph_name = oc.graph_name AND pr.coordinate = oc.coordinate
  JOIN graphitron_argmapping_site site
    ON site.graph_name = oc.graph_name AND site.coordinate = oc.application_coordinate
   AND site.directive_name = oc.application_directive AND site.ordinal = oc.application_ordinal
   AND site.owner = oc.application_owner
  JOIN graphitron_ast_argmapping_pair_entry pe
    ON pe.graph_name = site.graph_name AND pe.source_name = site.source_name
   AND pe.source_line = site.source_line AND pe.source_column = site.source_column
 WHERE oc.graph_name = ?1 AND oc.call_kind = 'ROUTINE' AND pe.target_kind = 'NAME'
   AND NOT EXISTS (SELECT 1 FROM sql_routine_parameter rp
                    WHERE rp.source_name = pr.routine_source_name AND rp.table_schema = pr.table_schema
                      AND rp.routine_name = pr.routine_name
                      AND (rp.jooq_name = pe.target_name OR REGEXP_LIKE(rp.jooq_name, '^arg[0-9]+$')))
 GROUP BY pe.graph_name, pe.source_name, pe.source_line, pe.source_column
