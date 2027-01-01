-- Build defect rule: the rows the occurrence-builds stage writes into graphitron_entry_defect. For
-- example a class an input object is built into that has no constructor graphitron can call gives one
-- BUILT_CLASS_UNBUILDABLE row at the input object.
-- The class an input object is built into, where nothing says how to make one: no public
-- constructor the code census can call, or a class no entry of the graph declares. At the argument or
-- input field built into it, the detail the class. A jOOQ record is built on the column axis instead.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'BUILT_CLASS_UNBUILDABLE' AS code,
       MIN(b.class_name) AS detail,
       'occurrence-builds' AS stage
  FROM graphitron_occurrence_built_class b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE b.graph_name = ?1 AND b.declared_via IN ('PARAMETER', 'MEMBER')
   AND b.record_table IS NULL
   AND NOT b.constructible
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A single node's decoded id handed whole to a place that cannot take it, at the @nodeId: a bean
-- member no decode shape fits, judged here, or a call parameter
-- graphitron_occurrence_node_id_parameter_defect states, which the stage stores first. Which it is
-- follows the key: a place whose shape is not the id's, a jOOQ tuple of the key's degree whose type
-- arguments disagree with it, or any other class, a whole key landing only on its record or a tuple
-- of it. The parameter or member is the detail, the least where uses differ.
-- An id written without @nodeId, inferred, is reported at the argument or input field it is.
SELECT v.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column), v.code,
       MIN(v.place_name), 'occurrence-builds'
  FROM (SELECT s.graph_name, o.element_coordinate,
               SUBSTRING(sm.bound, POSITION('#' IN sm.bound) + 1) AS place_name,
               CASE WHEN s.slot_shape = 'MISMATCH' THEN 'NODE_ID_SLOT_SHAPE_MISMATCH'
                    WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                                  WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate
                                    AND d.slot = s.slot) THEN NULL
                    WHEN EXISTS (SELECT 1 FROM graphitron_node_key x
                                  WHERE x.graph_name = k.graph_name AND x.type_name = k.node_type_name
                                    AND x.position = tc.degree - 1)
                     AND NOT EXISTS (SELECT 1 FROM graphitron_node_key x
                                      WHERE x.graph_name = k.graph_name AND x.type_name = k.node_type_name
                                        AND x.position >= tc.degree)
                    THEN 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT'
                    ELSE 'NODE_ID_KEY_ARITY_EXCEEDS_SLOT' END AS code
          FROM graphitron_occurrence_node_id_slot s
          JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
          JOIN graphitron_occurrence_node_id_slot_member sm
            ON sm.graph_name = s.graph_name AND sm.coordinate = s.coordinate AND sm.bound = s.slot
          -- A single node's id, whatever backs the node: a table's or one a @construct builds, the key's
          -- degree its positions either way; a container's is judged as a container.
          JOIN graphitron_occurrence_node_id_type k
            ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type k2
                            WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                              AND k2.node_type_name <> k.node_type_name)
          LEFT JOIN code_tuple_class tc ON tc.class_name = s.landing_class
         -- A member of a built class taking the whole key; a call parameter is the stored verdict's, below.
         WHERE s.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim_container k
                            WHERE k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate)
        UNION ALL
        SELECT so.graph_name, so.element_coordinate, pd.detail, pd.code
          FROM graphitron_occurrence_node_id_parameter_defect pd
          JOIN graphitron_occurrence_node_id_slot_parameter sp
            ON sp.graph_name = pd.graph_name AND sp.call_coordinate = pd.call_coordinate AND sp.call = pd.call
           AND sp.position = pd.position
          JOIN graphitron_occurrence so ON so.graph_name = sp.graph_name AND so.coordinate = sp.coordinate
         WHERE pd.graph_name = ?1 AND pd.code IN ('NODE_ID_SLOT_SHAPE_MISMATCH', 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT',
                        'NODE_ID_KEY_ARITY_EXCEEDS_SLOT')) v
  LEFT JOIN graphitron_directive_application_authored da
    ON da.graph_name = v.graph_name AND da.coordinate = v.element_coordinate
   AND da.directive_name = 'nodeId'
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = v.graph_name AND el.coordinate = v.element_coordinate AND da.graph_name IS NULL
 WHERE v.code IS NOT NULL AND COALESCE(da.source_line, el.source_line) IS NOT NULL
 GROUP BY v.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column), v.code
UNION ALL
-- A node id at a routine's parameter that no routine call decodes yet, at the @nodeId, the two
-- deferrals kept as one family so the union stays balanced. An id written without @nodeId, inferred,
-- is reported at the argument or input field it is; the parameter is the detail, the least where uses
-- differ.
SELECT rd.graph_name, rd.source_name, rd.source_line, rd.source_column, rd.code, rd.detail, rd.stage
  FROM (
  -- A list of node ids at a root @routine's parameter: a database function takes one value per
  -- parameter, an array for a list, and no routine call decodes a list of ids into one yet. A list of
  -- polymorphic ids draws the container's refusal alone.
  SELECT s.graph_name AS graph_name, COALESCE(da.source_name, el.source_name) AS source_name,
         COALESCE(da.source_line, el.source_line) AS source_line,
         COALESCE(da.source_column, el.source_column) AS source_column,
         'ROUTINE_NODE_ID_LIST_UNSUPPORTED' AS code, MIN(cp.parameter_name) AS detail,
         'occurrence-builds' AS stage
    FROM graphitron_occurrence_node_id_slot s
    JOIN graphitron_occurrence_node_id_slot_parameter sp
      ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
    -- The parameter as its call declares it, which names it.
    JOIN graphitron_occurrence_call_declared_parameter cp
      ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
     AND cp.position = sp.position AND cp.call_kind = 'ROUTINE'
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    LEFT JOIN graphitron_directive_application_authored da
      ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
     AND da.directive_name = 'nodeId'
    LEFT JOIN graphql_ast_element_entry el
      ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
   WHERE s.graph_name = ?1 AND s.list_depth > 0 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
     -- A list of polymorphic ids is no slot's at all, which is the author's to fix.
     AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim_container k
                      WHERE k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate)
   GROUP BY s.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
            COALESCE(da.source_column, el.source_column)
  UNION ALL
  -- Any node id at a routine step's parameter, a step of a child field's path: the child's routine
  -- call reads no key column out of a decoded id yet. The slot is deferred where nothing the author
  -- wrote is wrong with it, a list of ids or one id whose key column lands as the parameter's value;
  -- one id that lands no way is the written pair's refusal, a key column the parameter cannot take or
  -- a pair naming none, and draws that alone, as a polymorphic id draws the container's refusal.
  SELECT s.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
         COALESCE(da.source_column, el.source_column),
         'ROUTINE_STEP_NODE_ID_UNSUPPORTED', MIN(jp.parameter_name), 'occurrence-builds'
    FROM graphitron_occurrence_node_id_slot s
    JOIN graphitron_occurrence_node_id_slot_step_parameter ss
      ON ss.graph_name = s.graph_name AND ss.coordinate = s.coordinate AND ss.slot = s.slot
    -- The parameter as the step's routine declares it, which names it.
    JOIN graphitron_join_path_step_parameter jp
      ON jp.graph_name = ss.graph_name AND jp.coordinate = ss.step_coordinate AND jp.target_type = ss.target_type
     AND jp.position = ss.position AND jp.parameter_position = ss.parameter_position
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    LEFT JOIN graphitron_directive_application_authored da
      ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
     AND da.directive_name = 'nodeId'
    LEFT JOIN graphql_ast_element_entry el
      ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
   WHERE s.graph_name = ?1 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
     AND ((s.list_depth > 0
           -- A list of polymorphic ids is no slot's at all, which is the author's to fix.
           AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim_container k
                            WHERE k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate))
          OR EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                      WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot))
   GROUP BY s.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
            COALESCE(da.source_column, el.source_column)
  ) rd
UNION ALL
-- A polymorphic id graphitron does not generate yet, at the @nodeId: a valid id, decoded per member
-- only at a @service's or a field's @condition's parameter, where every member node decodes, and
-- compared only by a filter on the rows its field reads, where each member lands on a table the field
-- reads or on none, and keying a root lookup or a single child's on its table. Anywhere else the value
-- binds a predicate over a path or the id's own @condition, keys a lookup on a list below the root, or
-- is encoded. A routine's parameter, a root's or a child's step, holds one key column's value, which
-- names one node type, so it is no slot for a polymorphic id either. Quiet where the field runs an
-- @externalField, whose parameters are not stated here, and where its @service resolved to no method, whose own defect
-- says why. Quiet too where a @routine's argMapping projects a key column out of the id, as a
-- @service's projecting pair is: the pair is ARGMAPPING_KEY_COLUMN_UNRESOLVED where it is written, the
-- id having a key per member, so the one mistake draws one finding. Quiet as well where the container
-- has members sharing a table nothing tells apart, graphitron_shared_table_member's rows, which the
-- table-types stage refuses at its declaration as PARTICIPANTS_SHARE_A_TABLE and is the author's to
-- fix before any slot is.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_CONTAINER_NOT_AT_A_SLOT', cl.named, 'occurrence-builds'
  FROM graphitron_binding_claim_container k
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
   AND cl.claimer = k.claimer
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.element_coordinate = k.coordinate
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = k.graph_name AND da.coordinate = k.coordinate
   AND da.directive_name = 'nodeId'
 WHERE k.graph_name = ?1 AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM graphitron_shared_table_member sm
                    WHERE sm.graph_name = cl.graph_name AND sm.container_name = cl.named)
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence so
                     JOIN graphitron_occurrence_node_id_slot_call ss
                       ON ss.graph_name = so.graph_name AND ss.coordinate = so.coordinate
                     JOIN graphitron_occurrence_call_parameter sc
                       ON sc.graph_name = ss.graph_name AND sc.coordinate = ss.call_coordinate
                      AND sc.call = ss.call AND sc.position = ss.position
                    WHERE so.graph_name = k.graph_name AND so.element_coordinate = k.coordinate
                      -- A @service's, a getter's or a @condition's parameter, which decode an id per member;
                      -- not a @condition the id carries itself, applied on its node's one table.
                      AND (sc.call_kind IN ('SERVICE', 'GETTER')
                           OR sc.call_kind = 'CONDITION' AND ss.call_coordinate <> so.coordinate)
                      -- Every member node decodes there: one sharing its table with another binds
                      -- none, the decode not knowing which of them a key names.
                      AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                                        JOIN graphitron_node mn
                                          ON mn.graph_name = m.graph_name AND mn.type_name = m.member_type_name
                                       WHERE m.graph_name = cl.graph_name AND m.container_name = cl.named
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_over_table nt
                                                          WHERE nt.graph_name = so.graph_name
                                                            AND nt.coordinate = so.coordinate
                                                            AND nt.node_type_name = m.member_type_name)))
   -- A filter comparing the id on the rows its field reads: each member node on a table the field
   -- reads, its key compared there; or reached from it over the one key that carries the member's key
   -- back to it, graphitron_occurrence_node_id_carried's, compared on the field's own column; or
   -- stopped where its own need starts, joined to that table by no key, so its ids answer no row, or
   -- by several, which the stage refuses as ROUTE_AMBIGUOUS. A member reached over a key that carries
   -- nothing back, or with no need of its own where the field reads several tables, is not compared
   -- yet. Not where a path or a @condition takes the id, nor where it is a lookup's key.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_filter_term st
                    WHERE st.graph_name = o.graph_name AND st.coordinate = o.coordinate
                      -- A read's: a write, a routine's or a service's field compares nothing here.
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer fp
                                       WHERE fp.graph_name = fo.graph_name AND fp.coordinate = fo.coordinate
                                         AND fp.kind IN ('INSERT', 'UPDATE', 'DELETE', 'ROUTINE', 'SERVICE'))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_type_member m
                                        JOIN graphitron_node mn
                                          ON mn.graph_name = m.graph_name AND mn.type_name = m.member_type_name
                                       WHERE m.graph_name = cl.graph_name AND m.container_name = cl.named
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_type_over_table nt
                                                           JOIN graphitron_occurrence_binding_table rb
                                                             ON rb.graph_name = fo.graph_name
                                                            AND rb.coordinate = fo.coordinate
                                                            AND rb.table_source_name = nt.table_source_name
                                                            AND rb.table_schema = nt.table_schema
                                                            AND rb.table_name = nt.table_name
                                                          WHERE nt.graph_name = o.graph_name
                                                            AND nt.coordinate = o.coordinate
                                                            AND nt.node_type_name = m.member_type_name)
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_carried cr
                                                          WHERE cr.graph_name = o.graph_name
                                                            AND cr.coordinate = o.coordinate
                                                            AND cr.node_type_name = m.member_type_name)
                                         AND NOT EXISTS (SELECT 1 FROM graphitron_join_path_stop sp
                                                          WHERE sp.graph_name = o.graph_name
                                                            AND sp.coordinate = o.coordinate
                                                            AND sp.target_type = m.member_type_name))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                                       WHERE p.graph_name = o.graph_name AND p.coordinate = o.element_coordinate
                                         AND p.directive_name IN ('reference', 'referenceFor', 'condition'))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence ao
                                        JOIN graphitron_directive_application p
                                          ON p.graph_name = ao.graph_name AND p.coordinate = ao.element_coordinate
                                       WHERE ao.graph_name = o.graph_name AND ao.coordinate = o.argument_coordinate
                                         AND p.directive_name = 'lookupKey'))
   -- A key of a root lookup, or of a field below the root returning one object, on the table the
   -- lookup reads, where one member is the node over it: the key's binding is that member's, and an id
   -- of another member keys no row, its position answering null. Not where members a discriminator
   -- tells apart share the table, the key's columns then not saying which of them a row is, nor on a
   -- list below the root, whose read does not decode it yet; whether the field returns many is
   -- graphitron_field_many's.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                     JOIN graphitron_occurrence lo ON lo.graph_name = lk.graph_name AND lo.coordinate = lk.coordinate
                     JOIN graphitron_field lf ON lf.graph_name = lo.graph_name AND lf.coordinate = lo.element_coordinate
                    WHERE lk.graph_name = o.graph_name AND lk.key_coordinate = o.coordinate
                      AND lk.key_kind = 'NODE_ID'
                      AND (EXISTS (SELECT 1 FROM graphitron_occurrence_producer lp
                                    WHERE lp.graph_name = lk.graph_name AND lp.coordinate = lk.coordinate
                                      AND lp.start = 'ROOT')
                           OR NOT EXISTS (SELECT 1 FROM graphitron_field_many m
                                           WHERE m.graph_name = lf.graph_name AND m.type_name = lf.type_name
                                             AND m.field_name = lf.field_name))
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n1
                                        JOIN graphitron_occurrence_node_id n2
                                          ON n2.graph_name = n1.graph_name AND n2.coordinate = n1.coordinate
                                         AND n2.bound = n1.bound AND n2.node_type_name <> n1.node_type_name
                                       WHERE n1.graph_name = lk.graph_name AND n1.coordinate = lk.key_coordinate
                                         AND n1.bound = lk.key_bound))
   -- A root lookup's key argument the lookup states on no table it reads, no member being on one,
   -- which the lookup's own rule refuses as LOOKUP_KEY_OFF_TABLE.
   AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_producer lp
                     JOIN graphitron_directive_application p
                       ON p.graph_name = o.graph_name AND p.coordinate = o.element_coordinate
                      AND p.directive_name = 'lookupKey'
                    WHERE lp.graph_name = fo.graph_name AND lp.coordinate = fo.coordinate AND lp.start = 'ROOT'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_lookup_key lk
                                       WHERE lk.graph_name = o.graph_name AND lk.key_coordinate = o.coordinate))
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = fo.graph_name AND p.coordinate = fo.element_coordinate
                      AND p.directive_name = 'externalField')
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_landing_occurrence l
                    WHERE l.graph_name = o.graph_name AND l.landing_coordinate = o.coordinate
                      AND l.directive_name = 'routine' AND l.receives = 'COLUMN')
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = fo.graph_name AND p.coordinate = fo.element_coordinate
                      AND p.directive_name = 'service'
                      AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence po
                                        JOIN graphitron_occurrence_producer_service ps
                                          ON ps.graph_name = po.graph_name
                                         AND ps.coordinate = po.coordinate
                                       WHERE po.graph_name = fo.graph_name
                                         AND po.element_coordinate = fo.element_coordinate))
UNION ALL
-- A polymorphic id at a parameter whose container cannot be decoded per member, at the @nodeId: a
-- container carrying @table itself, which binds one table and no members, or a parameter whose shape
-- is not the argument's. A container whose members bind no table is binding-claims'
-- NODE_ID_MEMBER_NOT_NODE_TYPE, its members being no nodes.
SELECT v.graph_name, da.source_name, da.source_line, da.source_column, v.code,
       MIN(v.parameter_name), 'occurrence-builds'
  FROM (SELECT cl.graph_name, cl.coordinate AS element_coordinate, cp.parameter_name,
               CASE WHEN EXISTS (SELECT 1 FROM graphitron_tabletype ct
                                  WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
                    THEN 'NODE_ID_SINGLE_TABLE_CONTAINER' END AS code
          FROM graphitron_binding_claim_container k
          JOIN graphitron_binding_claim cl
            ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
           AND cl.claimer = k.claimer
          JOIN graphitron_occurrence so ON so.graph_name = k.graph_name AND so.element_coordinate = k.coordinate
          JOIN graphitron_occurrence_node_id_slot_call ss
            ON ss.graph_name = so.graph_name AND ss.coordinate = so.coordinate
          JOIN graphitron_occurrence_call_declared_parameter cp
            ON cp.graph_name = ss.graph_name AND cp.coordinate = ss.call_coordinate AND cp.call = ss.call
           AND cp.position = ss.position
         WHERE k.graph_name = ?1 AND cp.call_kind IN ('SERVICE', 'CONDITION', 'GETTER')
        UNION ALL
        SELECT k.graph_name, k.coordinate, cp.parameter_name, 'NODE_ID_SLOT_SHAPE_MISMATCH'
          FROM graphitron_binding_claim_container k
          JOIN graphitron_occurrence so ON so.graph_name = k.graph_name AND so.element_coordinate = k.coordinate
          JOIN graphitron_occurrence_node_id_slot_call ss
            ON ss.graph_name = so.graph_name AND ss.coordinate = so.coordinate
          JOIN graphitron_occurrence_node_id_slot s
            ON s.graph_name = ss.graph_name AND s.coordinate = ss.coordinate AND s.slot = ss.slot
          JOIN graphitron_occurrence_call_declared_parameter cp
            ON cp.graph_name = ss.graph_name AND cp.coordinate = ss.call_coordinate AND cp.call = ss.call
           AND cp.position = ss.position
         WHERE k.graph_name = ?1 AND s.slot_shape = 'MISMATCH' AND cp.call_kind IN ('SERVICE', 'CONDITION', 'GETTER')) v
  JOIN graphitron_directive_application_authored da
    ON da.graph_name = v.graph_name AND da.coordinate = v.element_coordinate
   AND da.directive_name = 'nodeId'
 WHERE v.code IS NOT NULL AND da.source_line IS NOT NULL
 GROUP BY v.graph_name, da.source_name, da.source_line, da.source_column, v.code
UNION ALL
-- A polymorphic id's per-member defects, one at the @nodeId whichever members it names, raised from
-- the members graphitron_occurrence_build_entry_defect_member_rule states, which the stage stores
-- first.
SELECT DISTINCT m.graph_name, m.source_name, m.source_line, m.source_column, m.code,
       CAST(NULL AS VARCHAR), 'occurrence-builds'
  FROM graphitron_entry_defect_member m
 WHERE m.graph_name = ?1 AND m.stage = 'occurrence-builds'
UNION ALL
-- The written pair's refusals at a node id, under some occurrence of the call, at the reference, or at
-- the @routine application, which names no method, once per site and code: a call parameter's as
-- graphitron_occurrence_node_id_parameter_defect states them, a key column the parameter cannot take or a pair naming no column; a
-- routine step's, the second and third arms, as their own slot states them; and a $tenant pair's. One
-- family kept as one so the union stays balanced.
SELECT kt.graph_name, kt.source_name, kt.source_line, kt.source_column, kt.code, kt.detail, kt.stage
  FROM (
  SELECT ca.graph_name AS graph_name, COALESCE(site.source_name, ra.source_name) AS source_name,
         COALESCE(site.source_line, ra.source_line) AS source_line,
         COALESCE(site.source_column, ra.source_column) AS source_column,
         ca.code AS code, MIN(ca.detail) AS detail, 'occurrence-builds' AS stage
    FROM graphitron_occurrence_node_id_parameter_defect ca
    JOIN graphitron_occurrence_call oc
      ON oc.graph_name = ca.graph_name AND oc.coordinate = ca.call_coordinate AND oc.call = ca.call
    -- The call's code reference, by the key the call carries.
    LEFT JOIN graphitron_code_reference site
      ON site.graph_name = oc.graph_name AND site.coordinate = oc.application_coordinate
     AND site.directive_name = oc.application_directive AND site.ordinal = oc.application_ordinal
     AND site.owner = oc.application_owner
    -- A call naming no reference, a routine's, at the application it came from.
    LEFT JOIN graphitron_directive_application_authored ra
      ON site.graph_name IS NULL AND ra.graph_name = oc.graph_name AND ra.coordinate = oc.application_coordinate
     AND ra.directive_name = oc.application_directive AND ra.ordinal = oc.application_ordinal
   WHERE ca.graph_name = ?1 AND ca.code IN ('NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT', 'NODE_ID_COLUMN_UNNAMED')
     AND COALESCE(site.source_line, ra.source_line) IS NOT NULL
   GROUP BY ca.graph_name, COALESCE(site.source_name, ra.source_name), COALESCE(site.source_line, ra.source_line),
            COALESCE(site.source_column, ra.source_column), ca.code
  UNION ALL
  -- A routine step's parameter a pair projects a node id's key column into, where the catalog's type
  -- for the parameter is not the column's, at the @routine application the pair is written in: as a
  -- root routine's, the key column the pair's landing states. A list at a routine step is deferred,
  -- above.
  SELECT ss.graph_name, ra.source_name, ra.source_line, ra.source_column,
         'NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT',
         MIN('key column ' || c.column_name || ' is ' || c.binding_type
             || ', and the parameter it binds to is declared ' || s.erased_class
             || ': Declare it ' || REGEXP_REPLACE(c.binding_type, '^.*[.]', '')), 'occurrence-builds'
    FROM graphitron_occurrence_node_id_slot_step_parameter ss
    JOIN graphitron_occurrence_node_id_slot s
      ON s.graph_name = ss.graph_name AND s.coordinate = ss.coordinate AND s.slot = ss.slot
    JOIN graphitron_join_path_step_parameter_pair spp
      ON spp.graph_name = ss.graph_name AND spp.coordinate = ss.step_coordinate
     AND spp.target_type = ss.target_type AND spp.position = ss.position
     AND spp.parameter_position = ss.parameter_position
    JOIN graphitron_argmapping_landing_key_column lk
      ON lk.graph_name = spp.graph_name AND lk.coordinate = spp.pair_coordinate
     AND lk.directive_name = spp.directive_name AND lk.ordinal = spp.ordinal AND lk.owner = spp.owner
     AND lk.target_kind = spp.target_kind AND lk.target_name = spp.target_name
     AND lk.call_coordinate = spp.coordinate
    JOIN graphitron_occurrence_node_id n
      ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.node_type_name = lk.node_type_name
     AND n.position = lk.position
    JOIN sql_column c
      ON c.source_name = n.table_source_name AND c.table_schema = n.table_schema
     AND c.table_name = n.table_name AND c.column_name = n.column_name
    JOIN graphitron_directive_application_authored ra
      ON ra.graph_name = spp.graph_name AND ra.coordinate = spp.pair_coordinate
     AND ra.directive_name = spp.directive_name AND ra.ordinal = spp.ordinal
   WHERE ss.graph_name = ?1 AND s.list_depth = 0 AND ra.source_line IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                      WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate
                        AND d.slot = s.slot AND d.node_type_name = lk.node_type_name)
   GROUP BY ss.graph_name, ra.source_name, ra.source_line, ra.source_column
  UNION ALL
  -- The same at a routine step's parameter, at the @routine application the pair is written in.
  SELECT ss.graph_name, ra.source_name, ra.source_line, ra.source_column, 'NODE_ID_COLUMN_UNNAMED',
         MIN(jp.parameter_name), 'occurrence-builds'
    FROM graphitron_occurrence_node_id_slot_step_parameter ss
    JOIN graphitron_occurrence_node_id_slot s
      ON s.graph_name = ss.graph_name AND s.coordinate = ss.coordinate AND s.slot = ss.slot
    JOIN graphitron_join_path_step_parameter jp
      ON jp.graph_name = ss.graph_name AND jp.coordinate = ss.step_coordinate AND jp.target_type = ss.target_type
     AND jp.position = ss.position AND jp.parameter_position = ss.parameter_position
    JOIN graphitron_join_path_step_parameter_pair spp
      ON spp.graph_name = ss.graph_name AND spp.coordinate = ss.step_coordinate
     AND spp.target_type = ss.target_type AND spp.position = ss.position
     AND spp.parameter_position = ss.parameter_position
    JOIN graphitron_argmapping_landing_occurrence l
      ON l.graph_name = spp.graph_name AND l.coordinate = spp.pair_coordinate
     AND l.directive_name = spp.directive_name AND l.ordinal = spp.ordinal AND l.owner = spp.owner
     AND l.target_kind = spp.target_kind AND l.target_name = spp.target_name
     AND l.call_coordinate = spp.coordinate AND l.landing_coordinate = s.coordinate AND l.receives = 'WHOLE'
    JOIN graphitron_directive_application_authored ra
      ON ra.graph_name = spp.graph_name AND ra.coordinate = spp.pair_coordinate
     AND ra.directive_name = spp.directive_name AND ra.ordinal = spp.ordinal
   WHERE ss.graph_name = ?1 AND s.list_depth = 0 AND ra.source_line IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                      WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot)
     -- One node's id: several node types' is a container, judged as one.
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence io
                       JOIN graphitron_binding_claim_container k
                         ON k.graph_name = io.graph_name AND k.coordinate = io.element_coordinate
                      WHERE io.graph_name = s.graph_name AND io.coordinate = s.coordinate)
   GROUP BY ss.graph_name, ra.source_name, ra.source_line, ra.source_column
  UNION ALL
  -- The same at a $tenant pair, whose value is read as the tenant column's: at the pair.
  SELECT DISTINCT l.graph_name, pr.source_name, pr.source_line, pr.source_column, 'NODE_ID_COLUMN_UNNAMED',
         '$tenant', 'occurrence-builds'
    FROM graphitron_argmapping_landing_occurrence l
    JOIN graphitron_argmapping_pair pr
      ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
     AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
     AND pr.target_kind = l.target_kind AND pr.target_name = l.target_name
   WHERE l.graph_name = ?1 AND l.target_kind = 'TENANT' AND l.receives = 'WHOLE'
     AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                  WHERE n.graph_name = l.graph_name AND n.coordinate = l.landing_coordinate)
       ) kt
