-- The occurrence-bindings stage's defects of a @nodeId written in its foreign form, typeId: and
-- keyColumns:, judged at the field's occurrences, whose source occurrence-depths has decided. The
-- declaration's own defects are binding-claims'; neither arm here judges an argument, an input field
-- or a field beside @reference, which that stage refuses.
-- A foreign typeId: on an output field an occurrence of which reads no row graphitron selected: the key
-- columns are read from that row, and what a service hands back, a jOOQ record of a table among it, or
-- no source at all, has none. A nesting field's occurrence reads its parent's row, so a foreign @nodeId on a
-- nesting type under a @table parent is admitted, and so is one on a type a @construct builds, whose
-- key slots the construct fills under a table row and a service's object alike. An occurrence under a nesting
-- one is the deferral's below. Reported at the @nodeId, once however many occurrences read no row.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_FOREIGN_NOT_ROW_FIELD' AS code, 'not read from a table row' AS detail,
       'occurrence-bindings' AS stage
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate AND o.kind = 'FIELD'
 WHERE cl.graph_name = ?1 AND (cl.kind = 'FOREIGN_NODE_ID' AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application r
                    WHERE r.graph_name = cl.graph_name AND r.coordinate = cl.coordinate
                      AND r.directive_name = 'reference')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_source_table st
                    WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate
                      AND st.basis = 'SELECTED')
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_nesting n
                    WHERE n.graph_name = o.graph_name AND n.coordinate = o.parent_coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_field df
                     JOIN graphitron_constructed_type ct
                       ON ct.graph_name = df.graph_name AND ct.type_name = df.type_name
                    WHERE df.graph_name = cl.graph_name AND df.coordinate = cl.coordinate))
UNION ALL
-- A foreign typeId: on a field an occurrence of which is under a nesting occurrence of a type no
-- @construct builds: the walk's encoder query reads one parent table per declaration, which holds for a
-- field of a @table type and not for a nesting type's field, whose parents may be several. The fields
-- of a type a @construct builds read the record its fetcher builds, its key slots filled under every
-- parent, so they are admitted. Graphitron does not generate the rest yet, and the generator stops on
-- the stored refusal before it reads the shape. Reported at the @nodeId, once however many such
-- occurrences, with no detail.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_FOREIGN_NESTING_DEFERRED', CAST(NULL AS VARCHAR), 'occurrence-bindings'
  FROM graphitron_binding_claim cl
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = cl.graph_name AND da.coordinate = cl.coordinate
   AND da.directive_name = 'nodeId'
  JOIN graphitron_occurrence o
    ON o.graph_name = cl.graph_name AND o.element_coordinate = cl.coordinate AND o.kind = 'FIELD'
  JOIN graphitron_occurrence_nesting n
    ON n.graph_name = o.graph_name AND n.coordinate = o.parent_coordinate
 WHERE cl.graph_name = ?1 AND (cl.kind = 'FOREIGN_NODE_ID' AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application r
                    WHERE r.graph_name = cl.graph_name AND r.coordinate = cl.coordinate
                      AND r.directive_name = 'reference')
   AND NOT EXISTS (SELECT 1 FROM graphitron_constructed_type ct
                    WHERE ct.graph_name = n.graph_name AND ct.type_name = n.target_type))
