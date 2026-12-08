-- The argMapping entries the argMapping pairs stage refuses for their sigils, one row per entry and
-- code: the stage raises the string's defect once per code from these rows, each row's detail a
-- part of that defect's, at the entry's position.
-- The arms are bracketed as a balanced tree, which nests them about log2 n deep: H2 keeps a parsed
-- copy of a union at every level of its nesting. The
-- $session arms read every argMapping entry whose right side reads the session handle, bare or by
-- member; those judging the member read it off the pair that names it, as
-- graphitron_argmapping_pair_session_member states it, at the entry the pair rides along.
(
(
SELECT sp.graph_name,
       sp.source_name,
       sp.source_line,
       sp.source_column,
       sp.position,
       'SESSION_BINDING_WITHOUT_IDENTITY' AS code,
       'argmapping-pairs' AS stage,
       sp.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry sp
 WHERE sp.graph_name = ?1 AND (sp.bound_to = '$session' OR LEFT(sp.bound_to, 9) = '$session.') AND (NOT EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name))
UNION ALL
-- The session is configured and no handle class is named, so there is nothing for the sigil to read.
SELECT sp.graph_name,
       sp.source_name,
       sp.source_line,
       sp.source_column,
       sp.position,
       'SESSION_HANDLE_UNNAMED' AS code,
       'argmapping-pairs' AS stage,
       sp.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry sp
 WHERE sp.graph_name = ?1 AND (sp.bound_to = '$session' OR LEFT(sp.bound_to, 9) = '$session.') AND (EXISTS (SELECT 1 FROM store_graph_session_supplied s WHERE s.graph_name = sp.graph_name)
   AND NOT EXISTS (SELECT 1 FROM store_graph_session_handle h WHERE h.graph_name = sp.graph_name))
)
UNION ALL
(
-- $session.<member> naming a member the handle does not offer. The detail is the member written;
-- what the handle does offer is graphitron_session_handle_member's rows, which a message joins in.
-- Only where the classpath holds the handle class, which is reported where it is configured.
SELECT pr.graph_name,
       pr.source_name,
       pr.source_line,
       pr.source_column,
       pr.position,
       'SESSION_MEMBER_UNKNOWN' AS code,
       'argmapping-pairs' AS stage,
       sm.member_name AS detail
  FROM graphitron_argmapping_pair_session_member sm
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = sm.graph_name AND pr.coordinate = sm.coordinate
   AND pr.directive_name = sm.directive_name AND pr.ordinal = sm.ordinal AND pr.owner = sm.owner
   AND pr.target_kind = sm.target_kind AND pr.target_name = sm.target_name
 WHERE sm.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_session_handle hf WHERE hf.graph_name = sm.graph_name)
   AND NOT EXISTS (SELECT 1 FROM graphitron_session_handle_member m
                    WHERE m.graph_name = sm.graph_name AND m.member_name = sm.member_name)
UNION ALL
-- $session.<member> naming a member two accessors offer, which has no single thing to read.
SELECT pr.graph_name,
       pr.source_name,
       pr.source_line,
       pr.source_column,
       pr.position,
       'SESSION_MEMBER_AMBIGUOUS' AS code,
       'argmapping-pairs' AS stage,
       sm.member_name AS detail
  FROM graphitron_argmapping_pair_session_member sm
  JOIN graphitron_argmapping_pair pr
    ON pr.graph_name = sm.graph_name AND pr.coordinate = sm.coordinate
   AND pr.directive_name = sm.directive_name AND pr.ordinal = sm.ordinal AND pr.owner = sm.owner
   AND pr.target_kind = sm.target_kind AND pr.target_name = sm.target_name
 WHERE sm.graph_name = ?1
   AND (SELECT COUNT(*) FROM graphitron_session_handle_member m
         WHERE m.graph_name = sm.graph_name AND m.member_name = sm.member_name) > 1
)
)
UNION ALL
(
(
-- The parameter is not declared as what it reads, on the full spelling. A primitive may bind its
-- boxed parameter and no other pair is loosened. What each bound parameter is declared as, beside
-- what the handle, or the one accessor the member names, yields. An ambiguous member has no single
-- yield and is reported as ambiguous instead. The parameter is the one the pair's left side names,
-- of the one method the mapping's code reference, which shares the pair's site key, resolved to; a
-- pair whose method is overloaded, missing or compiled without -parameters has none. The member is
-- the pair's stored one, sm, a pair with none reading the handle whole.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       t.position,
       'SESSION_BINDING_TYPE_MISMATCH' AS code,
       'argmapping-pairs' AS stage,
       t.bound_to || ': parameter ' || t.parameter_name || ' is ' || t.parameter_type
         || ', expected ' || t.expected AS detail
  FROM (SELECT pr.graph_name, pr.source_name, pr.source_line, pr.source_column, pr.position, pr.bound_to,
               cp.parameter_name, cp.parameter_type,
               CASE WHEN sm.member_name IS NULL
                    THEN (SELECT h.handle_class FROM store_graph_session_handle h WHERE h.graph_name = pr.graph_name)
                    ELSE (SELECT MAX(s.slot_type)
                            FROM graphitron_session_handle_member m
                            JOIN code_read_slot s
                              ON s.source_name = m.source_name AND s.class_name = m.class_name
                             AND s.method_name = m.method_name AND s.descriptor = m.descriptor
                           WHERE m.graph_name = pr.graph_name AND m.member_name = sm.member_name) END
                 AS expected
          FROM graphitron_argmapping_pair pr
          JOIN graphitron_code_reference_resolution reference
            ON reference.graph_name = pr.graph_name AND reference.coordinate = pr.coordinate
           AND reference.directive_name = pr.directive_name AND reference.ordinal = pr.ordinal
           AND reference.owner = pr.owner
          JOIN code_method_parameter cp
            ON cp.source_name = reference.source_name AND cp.class_name = reference.class_name
           AND cp.method_name = reference.method_name AND cp.descriptor = reference.descriptor
           AND cp.parameter_name = pr.target_name AND pr.target_kind = 'NAME'
          LEFT JOIN graphitron_argmapping_pair_session_member sm
            ON sm.graph_name = pr.graph_name AND sm.coordinate = pr.coordinate
           AND sm.directive_name = pr.directive_name AND sm.ordinal = pr.ordinal AND sm.owner = pr.owner
           AND sm.target_kind = pr.target_kind AND sm.target_name = pr.target_name
         -- The handle found is a filter rather than a join.
         WHERE pr.graph_name = ?1 AND (pr.bound_to = '$session' OR sm.member_name IS NOT NULL)
           AND EXISTS (SELECT 1 FROM graphitron_session_handle hf WHERE hf.graph_name = pr.graph_name)
           AND (sm.member_name IS NULL
            OR (SELECT COUNT(*) FROM graphitron_session_handle_member m
                 WHERE m.graph_name = pr.graph_name AND m.member_name = sm.member_name) = 1)) t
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
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_SITE_UNSUPPORTED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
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
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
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
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_KEY_MALFORMED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND (LEFT(p.bound_to, 9) = '$context.'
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
       'argmapping-pairs' AS stage,
       SUBSTRING(p.bound_to, 8) AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND (LEFT(p.bound_to, 7) = '$scope.'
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
       'argmapping-pairs' AS stage,
       p.target_name AS detail
  FROM graphitron_ast_argmapping_pair_entry p
  JOIN graphitron_argmapping_site site
    ON site.graph_name = p.graph_name AND site.source_name = p.source_name
   AND site.source_line = p.source_line AND site.source_column = p.source_column
  JOIN graphitron_code_reference_resolution reference
    ON reference.graph_name = site.graph_name AND reference.coordinate = site.coordinate
   AND reference.directive_name = site.directive_name AND reference.ordinal = site.ordinal
   AND reference.owner = site.owner
 WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME'
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter cp
                    WHERE cp.source_name = reference.source_name
                      AND cp.class_name = reference.class_name
                      AND cp.method_name = reference.method_name
                      AND cp.descriptor = reference.descriptor
                      AND (cp.parameter_name = p.target_name OR cp.parameter_name IS NULL)))
)
)
)
