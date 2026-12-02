-- The argMapping pairs stage's own defects, off the entries, the sites it names its pairs by, the
-- code references and the classpath: a sigil naming something the graph does not offer.
WITH
-- Every argMapping entry whose right side reads the session handle, bare or by member. The member
-- is what follows the dot; a deeper path is refused where the sigil is scanned, not here.
session_pair (graph_name, source_name, source_line, source_column, position, target_kind, target_name,
              bound_to, member) AS (
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position, p.target_kind,
         p.target_name, p.bound_to,
         CASE WHEN p.bound_to = '$session' THEN CAST(NULL AS VARCHAR)
              ELSE SUBSTRING(p.bound_to, 10) END
    FROM graphitron_ast_argmapping_pair_entry p
   WHERE p.graph_name = ?1 AND (p.bound_to = '$session' OR LEFT(p.bound_to, 9) = '$session.')
),
-- A graph whose named handle class the classpath actually holds. Without it the member arms would
-- report a missing class as a missing member; the class itself is reported where it is configured.
session_handle_found (graph_name, handle_class) AS (
  SELECT h.graph_name, h.handle_class
    FROM store_graph_session_handle h
   WHERE h.graph_name = ?1 AND (EXISTS (SELECT 1 FROM code_graph_class c
                  WHERE c.graph_name = h.graph_name AND c.class_name = h.handle_class))
),
-- One accessor of the handle class under the property name $session.<member> names, the slots the
-- class declares itself: graphitron_session_handle_member's rows, read off the tables it joins.
handle_member (graph_name, member_name, source_name, class_name, method_name, descriptor) AS (
  SELECT handle.graph_name, slot.slot_name, slot.source_name, slot.class_name, slot.method_name,
         slot.descriptor
    FROM store_graph_session_handle handle
    JOIN code_graph_class source
      ON source.graph_name = handle.graph_name AND source.class_name = handle.handle_class
    JOIN code_read_slot slot
      ON slot.source_name = source.source_name AND slot.class_name = source.class_name
   WHERE handle.graph_name = ?1 AND (slot.declaring_class = slot.class_name)
),
session_unknown_member (graph_name, source_name, source_line, source_column, position, detail) AS (
  SELECT sp.graph_name, sp.source_name, sp.source_line, sp.source_column, sp.position, sp.member
    FROM session_pair sp
    JOIN session_handle_found hf ON hf.graph_name = sp.graph_name
   WHERE sp.graph_name = ?1 AND (sp.member IS NOT NULL
     AND NOT EXISTS (SELECT 1 FROM handle_member m
                      WHERE m.graph_name = sp.graph_name AND m.member_name = sp.member))
),
-- What each bound parameter is declared as, beside what the handle, or the one accessor the member
-- names, yields. An ambiguous member has no single yield and is reported as ambiguous instead. The
-- parameter is the one the entry's left side names, of the one method the mapping's code reference,
-- which shares the site's key, resolved to; an entry whose method is overloaded, missing or compiled
-- without -parameters has none.
session_binding_type (graph_name, source_name, source_line, source_column, position, bound_to,
                      parameter_name, parameter_type, expected) AS (
  SELECT sp.graph_name, sp.source_name, sp.source_line, sp.source_column, sp.position, sp.bound_to,
         cp.parameter_name, cp.parameter_type,
         CASE WHEN sp.member IS NULL
              THEN (SELECT h.handle_class FROM store_graph_session_handle h WHERE h.graph_name = sp.graph_name)
              ELSE (SELECT MAX(s.slot_type)
                      FROM handle_member m
                      JOIN code_read_slot s
                        ON s.source_name = m.source_name AND s.class_name = m.class_name
                       AND s.method_name = m.method_name AND s.descriptor = m.descriptor
                     WHERE m.graph_name = sp.graph_name AND m.member_name = sp.member) END
    FROM session_pair sp
    JOIN graphitron_argmapping_site site
      ON site.graph_name = sp.graph_name AND site.source_name = sp.source_name
     AND site.source_line = sp.source_line AND site.source_column = sp.source_column
    JOIN graphitron_code_reference reference
      ON reference.graph_name = site.graph_name AND reference.coordinate = site.coordinate
     AND reference.directive_name = site.directive_name AND reference.ordinal = site.ordinal
     AND reference.owner = site.owner
    JOIN code_method_parameter cp
      ON cp.source_name = reference.method_source_name AND cp.class_name = reference.method_class_name
     AND cp.method_name = reference.method_name AND cp.descriptor = reference.method_descriptor
     AND cp.parameter_name = sp.target_name AND sp.target_kind = 'NAME'
   -- The handle found is a filter rather than a join, so the site is looked up by the entry's position.
   WHERE sp.graph_name = ?1 AND EXISTS (SELECT 1 FROM session_handle_found hf WHERE hf.graph_name = sp.graph_name)
     AND (sp.member IS NULL
      OR (SELECT COUNT(*) FROM handle_member m
           WHERE m.graph_name = sp.graph_name AND m.member_name = sp.member) = 1)
),
-- Its arms are bracketed as a balanced tree, which nests them about log2 n deep: the rule groups
-- them whole, and H2 keeps a parsed copy of a union at every level of its nesting.
pair_defect (graph_name, source_name, source_line, source_column, position, code, detail) AS (
  (
  (
  SELECT sp.graph_name, sp.source_name, sp.source_line, sp.source_column, sp.position,
         'SESSION_BINDING_WITHOUT_IDENTITY', sp.bound_to
    FROM session_pair sp
   WHERE sp.graph_name = ?1 AND (NOT EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name))
  UNION ALL
  -- The session is configured and no handle class is named, so there is nothing for the sigil to read.
  SELECT sp.graph_name, sp.source_name, sp.source_line, sp.source_column, sp.position,
         'SESSION_HANDLE_UNNAMED', sp.bound_to
    FROM session_pair sp
   WHERE sp.graph_name = ?1 AND (EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name)
     AND NOT EXISTS (SELECT 1 FROM store_graph_session_handle h WHERE h.graph_name = sp.graph_name))
  )
  UNION ALL
  (
  -- $session.<member> naming a member the handle does not offer. The detail is the member written;
  -- what the handle does offer is graphitron_session_handle_member's rows, which a message joins in.
  SELECT u.graph_name, u.source_name, u.source_line, u.source_column, u.position,
         'SESSION_MEMBER_UNKNOWN', u.detail
    FROM session_unknown_member u
 WHERE u.graph_name = ?1
  UNION ALL
  -- $session.<member> naming a member two accessors offer, which has no single thing to read.
  SELECT sp.graph_name, sp.source_name, sp.source_line, sp.source_column, sp.position,
         'SESSION_MEMBER_AMBIGUOUS', sp.member
    FROM session_pair sp
   WHERE sp.graph_name = ?1 AND (sp.member IS NOT NULL
     AND (SELECT COUNT(*) FROM handle_member m
           WHERE m.graph_name = sp.graph_name AND m.member_name = sp.member) > 1)
  )
  )
  UNION ALL
  (
  (
  -- The parameter is not declared as what it reads, on the full spelling. A primitive may bind its
  -- boxed parameter and no other pair is loosened.
  SELECT t.graph_name, t.source_name, t.source_line, t.source_column, t.position,
         'SESSION_BINDING_TYPE_MISMATCH',
         t.bound_to || ': parameter ' || t.parameter_name || ' is ' || t.parameter_type
           || ', expected ' || t.expected
    FROM session_binding_type t
   WHERE t.graph_name = ?1 AND (t.expected IS NOT NULL
     AND t.parameter_type <> t.expected
     AND NOT EXISTS (SELECT 1 FROM (VALUES ('boolean', 'java.lang.Boolean'), ('byte', 'java.lang.Byte'),
                                           ('char', 'java.lang.Character'), ('short', 'java.lang.Short'),
                                           ('int', 'java.lang.Integer'), ('long', 'java.lang.Long'),
                                           ('float', 'java.lang.Float'), ('double', 'java.lang.Double'))
                            b (prim, boxed)
                      WHERE b.prim = t.expected AND b.boxed = t.parameter_type))
  UNION ALL
  (
  -- A $context pair written well, at a site whose generated code does not read it yet. A context
  -- value means something wherever a method or routine is called, so this is a deferral rather than
  -- an author error. A @service's call, root or child, reads the parameter's fill, which
  -- graphitron_call_context_key states for the pair, so every @service site admits it; @condition,
  -- @routine, @outbox, a reference step's condition and @record still refuse it. The detail is the
  -- pair's right side as written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'CONTEXT_SITE_UNSUPPORTED', p.bound_to
    FROM graphitron_ast_argmapping_pair_entry p
   WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
     AND CHAR_LENGTH(p.bound_to) > 9 AND POSITION('.' IN SUBSTRING(p.bound_to, 10)) = 0
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site s
                      WHERE s.graph_name = p.graph_name AND s.source_name = p.source_name
                        AND s.source_line = p.source_line AND s.source_column = p.source_column
                        AND s.directive_name = 'service' AND s.owner = 'service'))
  UNION ALL
  -- $parentKeys under any directive but @condition: only a condition is folded into a statement
  -- graphitron builds for a batch of parents, whose keys the sigil names, so no other site has a
  -- batch it could mean. The detail is the pair's right side as written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'PARENT_KEYS_SITE_UNSUPPORTED', p.bound_to
    FROM graphitron_ast_argmapping_pair_entry p
   WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND p.bound_to = '$parentKeys'
     AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site s
                      WHERE s.graph_name = p.graph_name AND s.source_name = p.source_name
                        AND s.source_line = p.source_line AND s.source_column = p.source_column
                        AND s.directive_name = 'condition' AND s.owner = 'condition'))
  )
  )
  UNION ALL
  (
  -- A $context pair not written as one parameter and exactly one key: nothing after the dot, a
  -- second dot, or $tenant on its left, which names no parameter to fill. It fills nothing at any
  -- site, so this is the author's to fix. The detail is the pair's right side as written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'CONTEXT_KEY_MALFORMED', p.bound_to
    FROM graphitron_ast_argmapping_pair_entry p
   WHERE p.graph_name = ?1 AND (LEFT(p.bound_to, 9) = '$context.'
     AND (p.target_kind <> 'NAME' OR CHAR_LENGTH(p.bound_to) = 9
          OR POSITION('.' IN SUBSTRING(p.bound_to, 10)) > 0))
  UNION ALL
  (
  -- $scope.<member> naming no member of the field's scope. The detail is the member written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'SCOPE_MEMBER_UNKNOWN', SUBSTRING(p.bound_to, 8)
    FROM graphitron_ast_argmapping_pair_entry p
   WHERE p.graph_name = ?1 AND (LEFT(p.bound_to, 7) = '$scope.'
     AND SUBSTRING(p.bound_to, 8) NOT IN ('coordinate', 'operationName', 'alias'))
  UNION ALL
  -- A name on an entry's left side that no parameter of the called method carries: the method the
  -- mapping's code reference, which shares the site's key, resolved to. Silent where the reference
  -- resolved to no single method, or the method was compiled without parameter names, which
  -- PARAMETER_NAMES_MISSING and the reference's own defects report; a root @routine's names are judged
  -- with the routine's call at occurrence-producers, and @outbox's where its names are. The detail is the name written.
  SELECT p.graph_name, p.source_name, p.source_line, p.source_column, p.position,
         'ARGMAPPING_PARAMETER_UNKNOWN', p.target_name
    FROM graphitron_ast_argmapping_pair_entry p
    JOIN graphitron_argmapping_site site
      ON site.graph_name = p.graph_name AND site.source_name = p.source_name
     AND site.source_line = p.source_line AND site.source_column = p.source_column
    JOIN graphitron_code_reference reference
      ON reference.graph_name = site.graph_name AND reference.coordinate = site.coordinate
     AND reference.directive_name = site.directive_name AND reference.ordinal = site.ordinal
     AND reference.owner = site.owner AND reference.method_descriptor IS NOT NULL
   WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME'
     AND NOT EXISTS (SELECT 1 FROM code_method_parameter cp
                      WHERE cp.source_name = reference.method_source_name
                        AND cp.class_name = reference.method_class_name
                        AND cp.method_name = reference.method_name
                        AND cp.descriptor = reference.method_descriptor
                        AND (cp.parameter_name = p.target_name OR cp.parameter_name IS NULL)))
  )
  )
  )
)
-- $tenant names the tenant of a @service's call; anywhere else nothing reads it yet. The detail is
-- the directive the mapping is written under.
SELECT DISTINCT p.graph_name, p.source_name, p.source_line, p.source_column, 'TENANT_SITE_UNSUPPORTED' AS code,
       s.directive_name AS detail, 'argmapping-pairs' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_argmapping_pair_entry p
  JOIN graphitron_argmapping_site s
    ON s.graph_name = p.graph_name AND s.source_name = p.source_name
   AND s.source_line = p.source_line AND s.source_column = p.source_column
 WHERE p.graph_name = ?1 AND (p.target_kind = 'TENANT'
   AND NOT (s.directive_name = 'service' AND s.owner = 'service' AND s.kind = 'ROOT')
   -- With no tenant column nothing routes by it anywhere, which TENANT_ROUTES_NOTHING says.
   AND EXISTS (SELECT 1 FROM store_graph_tenant_column t WHERE t.graph_name = p.graph_name))
UNION ALL
-- A mapping that does not parse, at the string: it writes no entries, so every parameter would be
-- bound by name as though nothing were written. The detail is what the parse said.
SELECT u.graph_name, u.source_name, u.source_line, u.source_column, 'ARGMAPPING_UNPARSEABLE' AS code,
       u.message AS detail, 'argmapping-pairs' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_ast_argmapping_unparsed_entry u
 WHERE u.graph_name = ?1
UNION ALL
-- Each string one of whose entries a rule above refuses, once per code; the entries are
-- graphitron_argmapping_pair_entry_defect_pair_rule's rows, written under it.
SELECT DISTINCT d.graph_name, d.source_name, d.source_line, d.source_column, d.code,
       CAST(NULL AS VARCHAR) AS detail, 'argmapping-pairs' AS stage, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM pair_defect d
 WHERE d.graph_name = ?1
