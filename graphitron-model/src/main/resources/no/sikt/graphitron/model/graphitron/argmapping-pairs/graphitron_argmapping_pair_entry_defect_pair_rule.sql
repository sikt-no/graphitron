-- The entries under the argMapping pairs stage's sigil defects, one row per entry and code, which
-- ArgMappingPairDefects writes under the strings that stage's rule view raises from the same
-- statement.
-- The entries under the argMapping pairs stage's sigil defects, one row per entry and code, which
-- ArgMappingPairDefects writes under the strings that stage's rule view raises from the same
-- statement.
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
)
-- The arms are bracketed as a balanced tree, which nests them about log2 n deep: the defect rule
-- copies them whole, and H2 keeps a parsed copy of a union at every level of its nesting.
(
(
SELECT sp.graph_name,
       sp.source_name,
       sp.source_line,
       sp.source_column,
       sp.position,
       'SESSION_BINDING_WITHOUT_IDENTITY' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       sp.bound_to AS detail
  FROM session_pair sp
 WHERE sp.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = sp.source_name AND pd.source_line = sp.source_line AND pd.source_column = sp.source_column AND pd.code = 'SESSION_BINDING_WITHOUT_IDENTITY' AND pd.stage = ?2) AND (NOT EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name))
UNION ALL
-- The session is configured and no handle class is named, so there is nothing for the sigil to read.
SELECT sp.graph_name,
       sp.source_name,
       sp.source_line,
       sp.source_column,
       sp.position,
       'SESSION_HANDLE_UNNAMED' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       sp.bound_to AS detail
  FROM session_pair sp
 WHERE sp.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = sp.source_name AND pd.source_line = sp.source_line AND pd.source_column = sp.source_column AND pd.code = 'SESSION_HANDLE_UNNAMED' AND pd.stage = ?2) AND (EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name)
   AND NOT EXISTS (SELECT 1 FROM store_graph_session_handle h WHERE h.graph_name = sp.graph_name))
)
UNION ALL
(
-- $session.<member> naming a member the handle does not offer. The detail is the member written;
-- what the handle does offer is graphitron_session_handle_member's rows, which a message joins in.
SELECT u.graph_name,
       u.source_name,
       u.source_line,
       u.source_column,
       u.position,
       'SESSION_MEMBER_UNKNOWN' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       u.detail
  FROM session_unknown_member u
 WHERE u.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = u.source_name AND pd.source_line = u.source_line AND pd.source_column = u.source_column AND pd.code = 'SESSION_MEMBER_UNKNOWN' AND pd.stage = ?2)
UNION ALL
-- $session.<member> naming a member two accessors offer, which has no single thing to read.
SELECT sp.graph_name,
       sp.source_name,
       sp.source_line,
       sp.source_column,
       sp.position,
       'SESSION_MEMBER_AMBIGUOUS' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       sp.member AS detail
  FROM session_pair sp
 WHERE sp.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = sp.source_name AND pd.source_line = sp.source_line AND pd.source_column = sp.source_column AND pd.code = 'SESSION_MEMBER_AMBIGUOUS' AND pd.stage = ?2) AND (sp.member IS NOT NULL
   AND (SELECT COUNT(*) FROM handle_member m
         WHERE m.graph_name = sp.graph_name AND m.member_name = sp.member) > 1)
)
)
UNION ALL
(
(
-- The parameter is not declared as what it reads, on the full spelling. A primitive may bind its
-- boxed parameter and no other pair is loosened.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       t.position,
       'SESSION_BINDING_TYPE_MISMATCH' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       t.bound_to || ': parameter ' || t.parameter_name || ' is ' || t.parameter_type
         || ', expected ' || t.expected AS detail
  FROM session_binding_type t
 WHERE t.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = t.source_name AND pd.source_line = t.source_line AND pd.source_column = t.source_column AND pd.code = 'SESSION_BINDING_TYPE_MISMATCH' AND pd.stage = ?2) AND (t.expected IS NOT NULL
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
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_SITE_UNSUPPORTED' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = p.source_name AND pd.source_line = p.source_line AND pd.source_column = p.source_column AND pd.code = 'CONTEXT_SITE_UNSUPPORTED' AND pd.stage = ?2) AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
   AND CHAR_LENGTH(p.bound_to) > 9 AND POSITION('.' IN SUBSTRING(p.bound_to, 10)) = 0
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site s
                    WHERE s.graph_name = p.graph_name AND s.source_name = p.source_name
                      AND s.source_line = p.source_line AND s.source_column = p.source_column
                      AND s.directive_name = 'service' AND s.owner = 'service'))
UNION ALL
-- $parentKeys under any directive but @condition: no other site has a batch it could mean. The
-- detail is the pair's right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'PARENT_KEYS_SITE_UNSUPPORTED' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = p.source_name AND pd.source_line = p.source_line AND pd.source_column = p.source_column AND pd.code = 'PARENT_KEYS_SITE_UNSUPPORTED' AND pd.stage = ?2) AND (p.target_kind = 'NAME' AND p.bound_to = '$parentKeys'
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
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_KEY_MALFORMED' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = p.source_name AND pd.source_line = p.source_line AND pd.source_column = p.source_column AND pd.code = 'CONTEXT_KEY_MALFORMED' AND pd.stage = ?2) AND (LEFT(p.bound_to, 9) = '$context.'
   AND (p.target_kind <> 'NAME' OR CHAR_LENGTH(p.bound_to) = 9
        OR POSITION('.' IN SUBSTRING(p.bound_to, 10)) > 0))
UNION ALL
(
-- $scope.<member> naming no member of the field's scope. The detail is the member written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'SCOPE_MEMBER_UNKNOWN' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       SUBSTRING(p.bound_to, 8) AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = p.source_name AND pd.source_line = p.source_line AND pd.source_column = p.source_column AND pd.code = 'SCOPE_MEMBER_UNKNOWN' AND pd.stage = ?2) AND (LEFT(p.bound_to, 7) = '$scope.'
   AND SUBSTRING(p.bound_to, 8) NOT IN ('coordinate', 'operationName', 'alias'))
UNION ALL
-- A name on an entry's left side that no parameter of the called method carries: the method the
-- mapping's code reference, which shares the site's key, resolved to. Silent where the reference
-- resolved to no single method, or the method was compiled without parameter names, which
-- PARAMETER_NAMES_MISSING and the reference's own defects report; a root @routine's names are judged
-- with the routine's call at occurrence-producers, and @outbox's where its names are. The detail is the name written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'ARGMAPPING_PARAMETER_UNKNOWN' AS code,
       CAST(?2 AS VARCHAR) AS stage,
       p.target_name AS detail
  FROM graphitron_ast_argmapping_pair_entry p
  JOIN graphitron_argmapping_site site
    ON site.graph_name = p.graph_name AND site.source_name = p.source_name
   AND site.source_line = p.source_line AND site.source_column = p.source_column
  JOIN graphitron_code_reference reference
    ON reference.graph_name = site.graph_name AND reference.coordinate = site.coordinate
   AND reference.directive_name = site.directive_name AND reference.ordinal = site.ordinal
   AND reference.owner = site.owner AND reference.method_descriptor IS NOT NULL
 WHERE p.graph_name = ?1 AND EXISTS (SELECT 1 FROM graphitron_entry_defect pd WHERE pd.graph_name = ?1 AND pd.source_name = p.source_name AND pd.source_line = p.source_line AND pd.source_column = p.source_column AND pd.code = 'ARGMAPPING_PARAMETER_UNKNOWN' AND pd.stage = ?2) AND (p.target_kind = 'NAME'
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter cp
                    WHERE cp.source_name = reference.method_source_name
                      AND cp.class_name = reference.method_class_name
                      AND cp.method_name = reference.method_name
                      AND cp.descriptor = reference.method_descriptor
                      AND (cp.parameter_name = p.target_name OR cp.parameter_name IS NULL)))
)
)
)
