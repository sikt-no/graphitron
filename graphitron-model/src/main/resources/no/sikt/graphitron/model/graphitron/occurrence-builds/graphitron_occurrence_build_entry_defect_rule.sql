-- Build defect rule: the rows the occurrence-builds stage writes into graphitron_entry_defect. For
-- example a class an input object is built into that has no constructor graphitron can call gives one
-- BUILT_CLASS_UNBUILDABLE row at the input object.
WITH
-- A node id's places under a @service: a parameter of its call, or a member or record its input
-- object is built into where the root argument goes to one; the parameter is the call's, or the
-- root argument's for a member or record.
service_slot (graph_name, element_coordinate, parameter_name, slot_shape) AS (
  SELECT s.graph_name, o.element_coordinate, COALESCE(cp.parameter_name, rp.parameter_name),
         s.slot_shape
    FROM graphitron_occurrence_node_id_slot s
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    LEFT JOIN graphitron_occurrence_node_id_slot_parameter sp
      ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
    LEFT JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
     AND cp.position = sp.position
    LEFT JOIN graphitron_occurrence_call_parameter rp
      ON s.kind IN ('MEMBER', 'RECORD') AND rp.graph_name = o.graph_name AND rp.fill = 'ARGUMENT'
     AND rp.landing_coordinate = o.argument_coordinate AND rp.call_kind = 'SERVICE'
   WHERE s.graph_name = ?1 AND (cp.call_kind = 'SERVICE' OR rp.call_kind IS NOT NULL)
),
-- A container id's places under a @service: a parameter of its call, or a member or record its input
-- object is built into where the root argument goes to one.
container_slot (graph_name, coordinate, slot, kind, element_coordinate, container_name, landing_type,
                slot_shape) AS (
  SELECT DISTINCT s.graph_name, s.coordinate, s.slot, s.kind, o.element_coordinate, cl.named, s.landing_class,
         s.slot_shape
    FROM graphitron_occurrence_node_id_slot s
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    JOIN graphitron_binding_claim_container k
      ON k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate
    JOIN graphitron_binding_claim cl
      ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
     AND cl.claimer = k.claimer
    LEFT JOIN graphitron_occurrence_node_id_slot_parameter sp
      ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
    LEFT JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
     AND cp.position = sp.position
   WHERE s.graph_name = ?1 AND (cp.call_kind = 'SERVICE'
          OR s.kind IN ('MEMBER', 'RECORD')
             AND EXISTS (SELECT 1 FROM graphitron_occurrence_call_parameter rp
                          WHERE rp.graph_name = o.graph_name AND rp.fill = 'ARGUMENT'
                            AND rp.landing_coordinate = o.argument_coordinate
                            AND rp.call_kind = 'SERVICE'))
     AND NOT EXISTS (SELECT 1 FROM graphitron_tabletype ct
                      WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
),
member (graph_name, container_name, member_type_name, is_table, is_node) AS (
  SELECT pm.graph_name, pm.container_name, pm.member_type_name, tt.type_name IS NOT NULL,
         n.type_name IS NOT NULL
    FROM graphitron_type_member pm
    LEFT JOIN graphitron_tabletype tt
      ON tt.graph_name = pm.graph_name AND tt.type_name = pm.member_type_name
    LEFT JOIN graphitron_node n
      ON n.graph_name = pm.graph_name AND n.type_name = pm.member_type_name
   WHERE pm.graph_name = ?1
),
-- The members a polymorphic @nodeId's per-member defects name, as
-- graphitron_occurrence_build_entry_defect_member_rule states them for the member rows written
-- under each defect.
node_id_member (graph_name, source_name, source_line, source_column, code, member_type_name) AS (
  SELECT DISTINCT s.graph_name, da.source_name, da.source_line, da.source_column,
         'NODE_ID_MEMBER_NOT_NODE_TYPE', m.member_type_name
    FROM container_slot s
    JOIN member m
      ON m.graph_name = s.graph_name AND m.container_name = s.container_name
     AND m.is_table AND NOT m.is_node
    JOIN graphitron_directive_application da
      ON da.graph_name = s.graph_name AND da.coordinate = s.element_coordinate
     AND da.directive_name = 'nodeId' AND da.ordinal = 0
   WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL
  UNION ALL
  -- A member the id binds whose record the slot cannot take: no decode shape lands it there.
  SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
         'NODE_ID_SLOT_NOT_SUPERTYPE_OF_MEMBER', n.node_type_name
    FROM container_slot s
    JOIN graphitron_occurrence_node_id n
      ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.position = 0
    JOIN graphitron_directive_application da
      ON da.graph_name = s.graph_name AND da.coordinate = s.element_coordinate
     AND da.directive_name = 'nodeId' AND da.ordinal = 0
   WHERE s.graph_name = ?1 AND da.source_line IS NOT NULL AND s.kind IN ('PARAMETER', 'MEMBER') AND s.landing_type IS NOT NULL
     AND s.slot_shape <> 'MISMATCH'
     -- A container with a table-bound member that is no node is refused on that member first.
     AND NOT EXISTS (SELECT 1 FROM member x
                      WHERE x.graph_name = s.graph_name AND x.container_name = s.container_name
                        AND x.is_table AND NOT x.is_node)
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                      WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate AND d.slot = s.slot
                        AND d.bound = n.bound)
),
-- A call parameter a single node's id lands on that the id reaches no way: a parameter binding on the
-- slot with no graphitron_occurrence_binding_extraction row, which occurrence-builds writes and sweeps
-- before this rule runs. Which way it fails is the code, chosen from the stored facts beside it: a key
-- column the pair names whose value the parameter cannot take; a pair naming no column at a parameter
-- of one value; a place not in the id's shape; a tuple of the key's degree typed otherwise; any other
-- class, a whole key landing only on its record or a tuple of it. A named column that is no key
-- column is ARGMAPPING_KEY_COLUMN_UNRESOLVED's, and a list at a routine is deferred, below.
call_absent (graph_name, element_coordinate, call_coordinate, call_kind, call, code, detail) AS (
  SELECT sp.graph_name, o.element_coordinate, cp.coordinate, cp.call_kind, cp.call,
         CASE WHEN pj.position IS NOT NULL THEN 'NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT'
              WHEN l.receives = 'WHOLE' AND s.slot_shape <> 'MISMATCH' AND tc.class_name IS NULL
              THEN 'NODE_ID_COLUMN_UNNAMED'
              WHEN s.slot_shape = 'MISMATCH' THEN 'NODE_ID_SLOT_SHAPE_MISMATCH'
              WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                            WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                              AND x.bound = k.bound AND x.position = tc.degree - 1)
               AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                  AND x.bound = k.bound AND x.position >= tc.degree)
              THEN 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT'
              ELSE 'NODE_ID_KEY_ARITY_EXCEEDS_SLOT' END,
         CASE WHEN pj.position IS NOT NULL
              THEN 'key column ' || c.column_name || ' is ' || c.binding_type
                   || ', and the parameter it binds to is declared ' || COALESCE(s.declared_type, s.erased_class)
                   || ': Declare it '
                   || CASE WHEN s.list_depth > 0 THEN 'List<' || REGEXP_REPLACE(c.binding_type, '^.*[.]', '') || '>'
                           ELSE REGEXP_REPLACE(c.binding_type, '^.*[.]', '') END
              ELSE cp.parameter_name END
    FROM graphitron_occurrence_node_id_slot_parameter sp
    JOIN graphitron_occurrence_node_id_slot s
      ON s.graph_name = sp.graph_name AND s.coordinate = sp.coordinate AND s.slot = sp.slot
    JOIN graphitron_occurrence_call_parameter cp
      ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
     AND cp.position = sp.position
    JOIN graphitron_occurrence_binding_parameter b
      ON b.graph_name = sp.graph_name AND b.call_coordinate = sp.call_coordinate AND b.call = sp.call
     AND b.position = sp.position
    JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
    -- A single node's id, binding one table; a container's is judged as a container.
    JOIN graphitron_occurrence_node_id k
      ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.position = 0
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                      WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                        AND k2.bound <> k.bound)
    LEFT JOIN graphitron_occurrence_call_parameter_pair pp
      ON pp.graph_name = cp.graph_name AND pp.coordinate = cp.coordinate AND pp.call = cp.call
     AND pp.position = cp.position
    LEFT JOIN graphitron_argmapping_landing l
      ON l.graph_name = pp.graph_name AND l.coordinate = pp.pair_coordinate
     AND l.directive_name = pp.directive_name AND l.ordinal = pp.ordinal AND l.owner = pp.owner
     AND l.target_kind = pp.target_kind AND l.target_name = pp.target_name AND l.call_coordinate = pp.coordinate
     AND l.landing_coordinate = s.coordinate
    LEFT JOIN graphitron_occurrence_node_id_slot_projection pj
      ON pj.graph_name = sp.graph_name AND pj.call_coordinate = sp.call_coordinate AND pj.call = sp.call
     AND pj.position = sp.position
    LEFT JOIN graphitron_occurrence_node_id n
      ON n.graph_name = pj.graph_name AND n.coordinate = pj.coordinate AND n.bound = pj.bound
     AND n.position = pj.key_position
    LEFT JOIN sql_column c
      ON c.source_name = n.table_source_name AND c.table_schema = n.table_schema
     AND c.table_name = n.table_name AND c.column_name = n.column_name
    LEFT JOIN code_tuple_class tc ON tc.class_name = s.landing_class
   WHERE sp.graph_name = ?1 AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_binding_extraction e
                      WHERE e.graph_name = b.graph_name AND e.coordinate = b.coordinate AND e.bound = b.bound)
     AND NOT (cp.call_kind = 'ROUTINE' AND s.list_depth > 0)
     AND (l.receives IS DISTINCT FROM 'COLUMN' OR pj.position IS NOT NULL)
)
-- The class an input object is built into, where nothing says how to make one: no public
-- constructor the code census can call, or a class no entry of the graph declares. At the argument or
-- input field built into it, the detail the class. A jOOQ record is built on the column axis instead.
SELECT el.graph_name,
       el.source_name,
       el.source_line,
       el.source_column,
       'BUILT_CLASS_UNBUILDABLE' AS code,
       MIN(b.class_name) AS detail,
       'occurrence-builds' AS stage,
       CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_occurrence_built_class b
  JOIN graphitron_occurrence o ON o.graph_name = b.graph_name AND o.coordinate = b.coordinate
  JOIN graphql_ast_element_entry el ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate
 WHERE b.graph_name = ?1 AND b.declared_via IN ('PARAMETER', 'MEMBER')
   AND b.record_table IS NULL
   AND NOT b.constructible
 GROUP BY el.graph_name, el.source_name, el.source_line, el.source_column
UNION ALL
-- A single node's decoded id handed whole to a place that cannot take it, at the @nodeId: a bean
-- member no decode shape fits, judged here, or a call parameter call_absent judges. Which it is
-- follows the key: a place whose shape is not the id's, a jOOQ tuple of the key's degree whose type
-- arguments disagree with it, or any other class, a whole key landing only on its record or a tuple
-- of it. The parameter or member is the detail, the least where uses differ.
-- An id written without @nodeId, inferred, is reported at the argument or input field it is.
SELECT v.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column), v.code,
       MIN(v.place_name), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM (SELECT s.graph_name, o.element_coordinate,
               SUBSTRING(sm.bound, POSITION('#' IN sm.bound) + 1) AS place_name,
               CASE WHEN s.slot_shape = 'MISMATCH' THEN 'NODE_ID_SLOT_SHAPE_MISMATCH'
                    WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                                  WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate
                                    AND d.slot = s.slot) THEN NULL
                    WHEN EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                  WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                    AND x.bound = k.bound AND x.position = tc.degree - 1)
                     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id x
                                      WHERE x.graph_name = k.graph_name AND x.coordinate = k.coordinate
                                        AND x.bound = k.bound AND x.position >= tc.degree)
                    THEN 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT'
                    ELSE 'NODE_ID_KEY_ARITY_EXCEEDS_SLOT' END AS code
          FROM graphitron_occurrence_node_id_slot s
          JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
          JOIN graphitron_occurrence_node_id_slot_member sm
            ON sm.graph_name = s.graph_name AND sm.coordinate = s.coordinate AND sm.bound = s.slot
          -- A single node's id, binding one table; a container's is judged as a container.
          JOIN graphitron_occurrence_node_id k
            ON k.graph_name = s.graph_name AND k.coordinate = s.coordinate AND k.position = 0
           AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id k2
                            WHERE k2.graph_name = k.graph_name AND k2.coordinate = k.coordinate
                              AND k2.bound <> k.bound)
          LEFT JOIN code_tuple_class tc ON tc.class_name = s.landing_class
         -- A member of a built class taking the whole key; a call parameter is call_absent's.
         WHERE s.graph_name = ?1
           AND NOT EXISTS (SELECT 1 FROM graphitron_binding_claim_container k
                            WHERE k.graph_name = o.graph_name AND k.coordinate = o.element_coordinate)
        UNION ALL
        SELECT graph_name, element_coordinate, detail, code
          FROM call_absent
         WHERE graph_name = ?1 AND code IN ('NODE_ID_SLOT_SHAPE_MISMATCH', 'NODE_ID_KEY_TUPLE_TYPE_DISAGREEMENT',
                        'NODE_ID_KEY_ARITY_EXCEEDS_SLOT')) v
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = v.graph_name AND da.coordinate = v.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = v.graph_name AND el.coordinate = v.element_coordinate AND da.graph_name IS NULL
 WHERE v.code IS NOT NULL AND COALESCE(da.source_line, el.source_line) IS NOT NULL
 GROUP BY v.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column), v.code
UNION ALL
-- A list of node ids at a @routine's parameter, a root routine's call or a routine step of a child's
-- path, at the @nodeId: a database function takes one value per parameter, an array for a list, and
-- no routine call decodes a list of ids into one yet. An id written without @nodeId, inferred, is
-- reported at the argument or input field it is; the parameter is the detail, the least where uses
-- differ.
SELECT s.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
       COALESCE(da.source_column, el.source_column),
       'ROUTINE_NODE_ID_LIST_UNSUPPORTED', MIN(COALESCE(cp.parameter_name, jp.parameter_name)),
       'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_occurrence_node_id_slot s
  LEFT JOIN graphitron_occurrence_node_id_slot_parameter sp
    ON sp.graph_name = s.graph_name AND sp.coordinate = s.coordinate AND sp.slot = s.slot
  LEFT JOIN graphitron_occurrence_call_parameter cp
    ON cp.graph_name = sp.graph_name AND cp.coordinate = sp.call_coordinate AND cp.call = sp.call
   AND cp.position = sp.position AND cp.call_kind = 'ROUTINE'
  LEFT JOIN graphitron_occurrence_node_id_slot_step_parameter ss
    ON ss.graph_name = s.graph_name AND ss.coordinate = s.coordinate AND ss.slot = s.slot
  LEFT JOIN graphitron_join_path_step_parameter jp
    ON jp.graph_name = ss.graph_name AND jp.coordinate = ss.step_coordinate AND jp.target_type = ss.target_type
   AND jp.position = ss.position AND jp.parameter_position = ss.parameter_position
  JOIN graphitron_occurrence o ON o.graph_name = s.graph_name AND o.coordinate = s.coordinate
  LEFT JOIN graphitron_directive_application da
    ON da.graph_name = o.graph_name AND da.coordinate = o.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
  LEFT JOIN graphql_ast_element_entry el
    ON el.graph_name = o.graph_name AND el.coordinate = o.element_coordinate AND da.graph_name IS NULL
 WHERE s.graph_name = ?1 AND s.list_depth > 0 AND COALESCE(da.source_line, el.source_line) IS NOT NULL
   AND (cp.position IS NOT NULL OR jp.parameter_position IS NOT NULL)
 GROUP BY s.graph_name, COALESCE(da.source_name, el.source_name), COALESCE(da.source_line, el.source_line),
          COALESCE(da.source_column, el.source_column)
UNION ALL
-- A polymorphic id whose value reaches no Java parameter, at the @nodeId: the decode per member is
-- a parameter's, and anywhere else the value binds a predicate or is encoded. Quiet where the field
-- runs an @externalField or a @routine, whose parameters are not stated here, and where its
-- @service resolved to no method, whose own defect says why.
SELECT DISTINCT da.graph_name, da.source_name, da.source_line, da.source_column,
       'NODE_ID_CONTAINER_NOT_AT_A_SLOT', cl.named, 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM graphitron_binding_claim_container k
  JOIN graphitron_binding_claim cl
    ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
   AND cl.claimer = k.claimer
  JOIN graphitron_occurrence o ON o.graph_name = k.graph_name AND o.element_coordinate = k.coordinate
  JOIN graphitron_occurrence fo ON fo.graph_name = o.graph_name AND fo.coordinate = o.field_coordinate
  JOIN graphitron_directive_application da
    ON da.graph_name = k.graph_name AND da.coordinate = k.coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE k.graph_name = ?1 AND da.source_line IS NOT NULL
   AND NOT EXISTS (SELECT 1 FROM service_slot s
                    WHERE s.graph_name = k.graph_name AND s.element_coordinate = k.coordinate)
   AND NOT EXISTS (SELECT 1 FROM graphitron_directive_application p
                    WHERE p.graph_name = fo.graph_name AND p.coordinate = fo.element_coordinate
                      AND p.directive_name IN ('externalField', 'routine'))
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
-- container carrying @table itself, which binds one table and no members, a container none of
-- whose members binds a table, or a parameter whose shape is not the argument's.
SELECT v.graph_name, da.source_name, da.source_line, da.source_column, v.code,
       MIN(v.parameter_name), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM (SELECT cl.graph_name, cl.coordinate AS element_coordinate, s.parameter_name,
               CASE WHEN EXISTS (SELECT 1 FROM graphitron_tabletype ct
                                  WHERE ct.graph_name = cl.graph_name AND ct.type_name = cl.named)
                    THEN 'NODE_ID_SINGLE_TABLE_CONTAINER'
                    WHEN NOT EXISTS (SELECT 1 FROM graphitron_type_member pm
                                       JOIN graphitron_tabletype mt
                                         ON mt.graph_name = pm.graph_name
                                        AND mt.type_name = pm.member_type_name
                                      WHERE pm.graph_name = cl.graph_name
                                        AND pm.container_name = cl.named)
                    THEN 'NODE_ID_NO_TABLE_MEMBERS' END AS code
          FROM graphitron_binding_claim_container k
          JOIN graphitron_binding_claim cl
            ON cl.graph_name = k.graph_name AND cl.coordinate = k.coordinate AND cl.kind = k.kind
           AND cl.claimer = k.claimer
          JOIN service_slot s ON s.graph_name = k.graph_name AND s.element_coordinate = k.coordinate
         WHERE k.graph_name = ?1
        UNION ALL
        SELECT k.graph_name, k.coordinate, s.parameter_name, 'NODE_ID_SLOT_SHAPE_MISMATCH'
          FROM graphitron_binding_claim_container k
          JOIN service_slot s ON s.graph_name = k.graph_name AND s.element_coordinate = k.coordinate
         WHERE k.graph_name = ?1 AND s.slot_shape = 'MISMATCH') v
  JOIN graphitron_directive_application da
    ON da.graph_name = v.graph_name AND da.coordinate = v.element_coordinate
   AND da.directive_name = 'nodeId' AND da.ordinal = 0
 WHERE v.code IS NOT NULL AND da.source_line IS NOT NULL
 GROUP BY v.graph_name, da.source_name, da.source_line, da.source_column, v.code
UNION ALL
-- A polymorphic id's per-member defects, one at the @nodeId whichever members it names; the members
-- are graphitron_entry_defect_member's.
SELECT DISTINCT m.graph_name, m.source_name, m.source_line, m.source_column, m.code,
       CAST(NULL AS VARCHAR), 'occurrence-builds',
       CAST(?2 AS TIMESTAMP)
  FROM node_id_member m
 WHERE m.graph_name = ?1
UNION ALL
-- The written pair's refusals at a node id, under some occurrence of the call, at the reference, or at
-- the @routine application, which names no method, once per site and code: a call parameter's as
-- call_absent chooses them, a key column the parameter cannot take or a pair naming no column; a
-- routine step's, the second and third arms, as their own slot states them; and a $tenant pair's. One
-- family kept as one so the union stays balanced.
SELECT kt.graph_name, kt.source_name, kt.source_line, kt.source_column, kt.code, kt.detail, kt.stage,
       CAST(?2 AS TIMESTAMP)
  FROM (
  SELECT ca.graph_name AS graph_name, COALESCE(site.source_name, ra.source_name) AS source_name,
         COALESCE(site.source_line, ra.source_line) AS source_line,
         COALESCE(site.source_column, ra.source_column) AS source_column,
         ca.code AS code, MIN(ca.detail) AS detail, 'occurrence-builds' AS stage
    FROM call_absent ca
    JOIN graphitron_occurrence co ON co.graph_name = ca.graph_name AND co.coordinate = ca.call_coordinate
    LEFT JOIN graphitron_code_reference site
      ON site.graph_name = co.graph_name AND site.coordinate = co.element_coordinate
     AND ((ca.call_kind = 'SERVICE' AND site.directive_name = 'service' AND site.owner = 'service')
          OR (ca.call_kind = 'CONDITION' AND site.directive_name = 'condition' AND site.owner = 'condition'))
    -- A routine's call, at the application it came from.
    LEFT JOIN graphitron_occurrence_call oc
      ON ca.call_kind = 'ROUTINE' AND oc.graph_name = ca.graph_name AND oc.coordinate = ca.call_coordinate
     AND oc.call = ca.call
    LEFT JOIN graphitron_directive_application ra
      ON ra.graph_name = oc.graph_name AND ra.coordinate = oc.application_coordinate
     AND ra.directive_name = oc.application_directive AND ra.ordinal = oc.application_ordinal
   WHERE ca.graph_name = ?1 AND ca.code IN ('NODE_ID_KEY_COLUMN_TYPE_DISAGREEMENT', 'NODE_ID_COLUMN_UNNAMED')
     AND COALESCE(site.source_line, ra.source_line) IS NOT NULL
   GROUP BY ca.graph_name, COALESCE(site.source_name, ra.source_name), COALESCE(site.source_line, ra.source_line),
            COALESCE(site.source_column, ra.source_column), ca.code
  UNION ALL
  -- A routine step's parameter a pair projects a node id's key column into, where the catalog's type
  -- for the parameter is not the column's, at the @routine application the pair is written in: as a
  -- root routine's, the key column the pair's landing states. A list at a routine is deferred, below.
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
      ON n.graph_name = s.graph_name AND n.coordinate = s.coordinate AND n.bound = lk.bound
     AND n.position = lk.position
    JOIN sql_column c
      ON c.source_name = n.table_source_name AND c.table_schema = n.table_schema
     AND c.table_name = n.table_name AND c.column_name = n.column_name
    JOIN graphitron_directive_application ra
      ON ra.graph_name = spp.graph_name AND ra.coordinate = spp.pair_coordinate
     AND ra.directive_name = spp.directive_name AND ra.ordinal = spp.ordinal
   WHERE ss.graph_name = ?1 AND s.list_depth = 0 AND ra.source_line IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM graphitron_occurrence_node_id_shape d
                      WHERE d.graph_name = s.graph_name AND d.coordinate = s.coordinate
                        AND d.slot = s.slot AND d.bound = lk.bound)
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
    JOIN graphitron_argmapping_landing l
      ON l.graph_name = spp.graph_name AND l.coordinate = spp.pair_coordinate
     AND l.directive_name = spp.directive_name AND l.ordinal = spp.ordinal AND l.owner = spp.owner
     AND l.target_kind = spp.target_kind AND l.target_name = spp.target_name
     AND l.call_coordinate = spp.coordinate AND l.landing_coordinate = s.coordinate AND l.receives = 'WHOLE'
    JOIN graphitron_directive_application ra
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
    FROM graphitron_argmapping_landing l
    JOIN graphitron_argmapping_pair pr
      ON pr.graph_name = l.graph_name AND pr.coordinate = l.coordinate
     AND pr.directive_name = l.directive_name AND pr.ordinal = l.ordinal AND pr.owner = l.owner
     AND pr.target_kind = l.target_kind AND pr.target_name = l.target_name
   WHERE l.graph_name = ?1 AND l.target_kind = 'TENANT' AND l.receives = 'WHOLE'
     AND EXISTS (SELECT 1 FROM graphitron_occurrence_node_id n
                  WHERE n.graph_name = l.graph_name AND n.coordinate = l.landing_coordinate)
       ) kt
