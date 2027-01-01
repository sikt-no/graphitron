-- The argMapping entries the argMapping pairs stage refuses for their sigils, one row per entry and
-- code: the stage raises the string's defect once per code from these rows, each row's detail a
-- part of that defect's, at the entry's position.
-- The arms are bracketed as a balanced tree, which nests them about log2 n deep: H2 keeps a parsed
-- copy of a union at every level of its nesting. The
-- $session arms read every argMapping entry whose right side reads the session handle, bare or by
-- member; those judging the member read it off what the pair wrote, as
-- graphitron_spelled_session_member states it, at the entry the pair rides along. None of the $session
-- or $scope arms judges an entry of a @construct's mapping, which CONSTRUCT_SIGIL_UNSUPPORTED refuses
-- whole, so the author sees one refusal.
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site cs
                    WHERE cs.graph_name = sp.graph_name AND cs.source_name = sp.source_name
                      AND cs.source_line = sp.source_line AND cs.source_column = sp.source_column
                      AND cs.directive_name = 'construct')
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
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site cs
                    WHERE cs.graph_name = sp.graph_name AND cs.source_name = sp.source_name
                      AND cs.source_line = sp.source_line AND cs.source_column = sp.source_column
                      AND cs.directive_name = 'construct')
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
  FROM graphitron_argmapping_pair pr
  JOIN graphitron_spelled_session_member sm
    ON sm.graph_name = pr.graph_name AND sm.spelling = pr.bound_to
 WHERE pr.graph_name = ?1 AND pr.directive_name <> 'construct'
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
  FROM graphitron_argmapping_pair pr
  JOIN graphitron_spelled_session_member sm
    ON sm.graph_name = pr.graph_name AND sm.spelling = pr.bound_to
 WHERE pr.graph_name = ?1 AND pr.directive_name <> 'construct'
   AND (SELECT COUNT(*) FROM graphitron_session_handle_member m
         WHERE m.graph_name = sm.graph_name AND m.member_name = sm.member_name) > 1
)
)
UNION ALL
(
(
-- A parameter that does not take what $session hands it, judged as the parameter fit judges an
-- argument's value: what arrives is the handle, or what the one accessor the member names yields, and
-- the parameter takes it where it is declared as that class, as java.lang.Object, which takes any
-- value whole, or as the box of a primitive member. What each bound parameter is declared as, beside
-- what arrives. An ambiguous member has no single
-- yield and is reported as ambiguous instead. The parameter is the one the pair's left side names,
-- of the one method the mapping's code reference, which shares the pair's site key, resolved to; a
-- pair whose method is overloaded, missing or compiled without -parameters has none. The member is
-- the one what the pair wrote names, sm, a pair with none reading the handle whole.
SELECT t.graph_name,
       t.source_name,
       t.source_line,
       t.source_column,
       t.position,
       'PARAMETER_MISMATCH' AS code,
       'argmapping-pairs' AS stage,
       t.parameter_name || ' is ' || t.parameter_type || ' and receives ' || t.bound_to || ', a '
         || t.expected AS detail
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
          LEFT JOIN graphitron_spelled_session_member sm
            ON sm.graph_name = pr.graph_name AND sm.spelling = pr.bound_to
         -- The handle found is a filter rather than a join.
         WHERE pr.graph_name = ?1 AND pr.directive_name <> 'construct'
           AND (pr.bound_to = '$session' OR sm.member_name IS NOT NULL)
           AND EXISTS (SELECT 1 FROM graphitron_session_handle hf WHERE hf.graph_name = pr.graph_name)
           AND (sm.member_name IS NULL
            OR (SELECT COUNT(*) FROM graphitron_session_handle_member m
                 WHERE m.graph_name = pr.graph_name AND m.member_name = sm.member_name) = 1)) t
 WHERE t.graph_name = ?1 AND (t.expected IS NOT NULL
   AND t.parameter_type <> t.expected AND t.parameter_type <> 'java.lang.Object'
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
-- an author error: graphitron_argmapping_admission states which sites give it a meaning and which of
-- those do not generate it yet. A @service's call, root or child, reads the parameter's fill, which
-- graphitron_call_context_key states for the pair. The detail is the pair's right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_SITE_UNSUPPORTED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
  JOIN graphitron_argmapping_site s
    ON s.graph_name = p.graph_name AND s.source_name = p.source_name
   AND s.source_line = p.source_line AND s.source_column = p.source_column
  JOIN graphitron_argmapping_admission a
    ON a.directive_name = s.directive_name AND a.kind = s.kind AND a.context = 'CONTEXT'
 WHERE p.graph_name = ?1 AND (p.target_kind = 'NAME' AND LEFT(p.bound_to, 9) = '$context.'
   AND CHAR_LENGTH(p.bound_to) > 9 AND POSITION('.' IN SUBSTRING(p.bound_to, 10)) = 0
   AND a.generated = FALSE)
UNION ALL
-- A text anywhere but a @construct on a field of an @error type: only there does a text fill
-- something, the slot of a constant the error type carries. The error type is read off the
-- application as captured, this stage running before the applications are anchored. The detail is
-- the pair's right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'LITERAL_SITE_UNSUPPORTED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_argmapping_pair p
 WHERE p.graph_name = ?1 AND p.context = 'LITERAL'
   AND NOT (p.directive_name = 'construct'
            AND EXISTS (SELECT 1 FROM graphql_directive_application e
                         WHERE e.graph_name = p.graph_name AND e.directive_name = 'error'
                           AND e.coordinate = LEFT(p.coordinate, LOCATE('.', p.coordinate) - 1)))
UNION ALL
-- A sigil written where the site gives it no meaning: graphitron_argmapping_admission has no row
-- for its context at the site's kind, one that takes a mapping. $source is a routine's, $parentKeys a
-- condition's, $result, $error and $scope an outbox's, and a sigil no site knows, $tenant on the right
-- among them, is no site's. A text is not a sigil and has its own rule. The detail is the pair's
-- right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'SIGIL_SITE_UNSUPPORTED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_argmapping_pair p
  JOIN graphitron_argmapping_site s
    ON s.graph_name = p.graph_name AND s.coordinate = p.coordinate AND s.directive_name = p.directive_name
   AND s.ordinal = p.ordinal AND s.owner = p.owner
  JOIN graphitron_argmapping_site_kind k
    ON k.directive_name = s.directive_name AND k.kind = s.kind
 WHERE p.graph_name = ?1 AND (p.context_origin = 'WRITTEN' AND p.context <> 'LITERAL'
   AND k.takes_mapping = TRUE
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_admission a
                    WHERE a.directive_name = s.directive_name AND a.kind = s.kind
                      AND a.context = p.context))
)
)
UNION ALL
(
(
-- A $context pair not written as one parameter and exactly one key: nothing after the dot or no dot
-- at all, a second dot, or $tenant on its left, which names no parameter to fill. It fills nothing at
-- any site, so this is the author's to fix. The detail is the pair's right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONTEXT_KEY_MALFORMED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry p
 WHERE p.graph_name = ?1 AND (p.bound_to = '$context' OR (LEFT(p.bound_to, 9) = '$context.'
   AND (p.target_kind <> 'NAME' OR CHAR_LENGTH(p.bound_to) = 9
        OR POSITION('.' IN SUBSTRING(p.bound_to, 10)) > 0)))
UNION ALL
-- An entry of a mapping with a site that wrote no pair though no earlier entry names its target:
-- graphitron_argmapping_pair leaves out a sigil written in a shape its grammar does not take, such as
-- $parentKeys.x or $session.a.b, which names nothing. The detail is the right side as written.
SELECT e.graph_name,
       e.source_name,
       e.source_line,
       e.source_column,
       e.position,
       'SIGIL_MALFORMED' AS code,
       'argmapping-pairs' AS stage,
       e.bound_to AS detail
  FROM graphitron_ast_argmapping_pair_entry e
 WHERE e.graph_name = ?1
   AND EXISTS (SELECT 1 FROM graphitron_argmapping_site s
                WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                  AND s.source_line = e.source_line AND s.source_column = e.source_column)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_pair p
                    WHERE p.graph_name = e.graph_name AND p.source_name = e.source_name
                      AND p.source_line = e.source_line AND p.source_column = e.source_column
                      AND p.position = e.position)
   AND NOT EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry b
                    WHERE b.graph_name = e.graph_name AND b.source_name = e.source_name
                      AND b.source_line = e.source_line AND b.source_column = e.source_column
                      AND b.target_kind = e.target_kind AND b.target_name = e.target_name
                      AND b.position < e.position)
UNION ALL
-- An entry naming a parameter an earlier entry of the same mapping names: graphitron_argmapping_pair
-- keeps the first, and nothing says the author meant it rather than this one. Two $context pairs
-- written well are CONTEXT_KEY_DUPLICATE's, which reports each, and a payload key named twice in an
-- @outbox's mapping is OUTBOX_KEY_CONFLICT's. The detail is the parameter.
SELECT e.graph_name,
       e.source_name,
       e.source_line,
       e.source_column,
       e.position,
       'ARGMAPPING_PARAMETER_REPEATED' AS code,
       'argmapping-pairs' AS stage,
       e.target_name AS detail
  FROM graphitron_ast_argmapping_pair_entry e
 WHERE e.graph_name = ?1 AND e.target_kind = 'NAME'
   AND EXISTS (SELECT 1 FROM graphitron_argmapping_site s
                WHERE s.graph_name = e.graph_name AND s.source_name = e.source_name
                  AND s.source_line = e.source_line AND s.source_column = e.source_column
                  AND s.directive_name <> 'outbox')
   AND EXISTS (SELECT 1 FROM graphitron_ast_argmapping_pair_entry b
                WHERE b.graph_name = e.graph_name AND b.source_name = e.source_name
                  AND b.source_line = e.source_line AND b.source_column = e.source_column
                  AND b.target_kind = e.target_kind AND b.target_name = e.target_name
                  AND b.position < e.position
                  AND NOT (LEFT(e.bound_to, 9) = '$context.' AND CHAR_LENGTH(e.bound_to) > 9
                           AND POSITION('.' IN SUBSTRING(e.bound_to, 10)) = 0
                           AND LEFT(b.bound_to, 9) = '$context.' AND CHAR_LENGTH(b.bound_to) > 9
                           AND POSITION('.' IN SUBSTRING(b.bound_to, 10)) = 0))
UNION ALL
-- A @construct's slot filled from a sigil that means something there, $session, $scope or $result as
-- graphitron_argmapping_admission states, but that the generated construct does not read yet: it reads
-- only the parent's row. $context, deferred the same way, is CONTEXT_SITE_UNSUPPORTED's. The detail
-- is the pair's right side as written.
SELECT p.graph_name,
       p.source_name,
       p.source_line,
       p.source_column,
       p.position,
       'CONSTRUCT_SIGIL_UNSUPPORTED' AS code,
       'argmapping-pairs' AS stage,
       p.bound_to AS detail
  FROM graphitron_argmapping_pair p
 WHERE p.graph_name = ?1 AND (p.directive_name = 'construct' AND p.context <> 'CONTEXT'
   AND EXISTS (SELECT 1 FROM graphitron_argmapping_admission a
                WHERE a.directive_name = 'construct' AND a.kind = 'ROOT' AND a.context = p.context
                  AND a.generated = FALSE))
)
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
   AND SUBSTRING(p.bound_to, 8) NOT IN (SELECT sc.name FROM graphitron_outbox_scope_member sc)
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site cs
                    WHERE cs.graph_name = p.graph_name AND cs.source_name = p.source_name
                      AND cs.source_line = p.source_line AND cs.source_column = p.source_column
                      AND cs.directive_name = 'construct'))
UNION ALL
-- A name on an entry's left side that no parameter of the called method carries: the method the
-- mapping's code reference, which shares the site's key, resolved to. Silent where the reference
-- resolved to no single method, or the method was compiled without parameter names, which
-- PARAMETER_NAMES_MISSING and the reference's own defects report; a root @routine's names are judged
-- with the routine's call at occurrence-producers, and @outbox's where its names are; silent too at a
-- site taking no mapping. The detail is the name written.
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
   -- A mapping at a site taking none is ARGMAPPING_NOT_TAKEN's, whole.
   AND NOT EXISTS (SELECT 1 FROM graphitron_argmapping_site_kind k
                    WHERE k.directive_name = site.directive_name AND k.kind = site.kind
                      AND k.takes_mapping = FALSE)
   AND NOT EXISTS (SELECT 1 FROM code_method_parameter cp
                    WHERE cp.source_name = reference.source_name
                      AND cp.class_name = reference.class_name
                      AND cp.method_name = reference.method_name
                      AND cp.descriptor = reference.descriptor
                      AND (cp.parameter_name = p.target_name OR cp.parameter_name IS NULL)))
)
)
)
