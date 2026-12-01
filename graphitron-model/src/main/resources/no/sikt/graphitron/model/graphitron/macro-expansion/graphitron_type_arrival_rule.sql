-- A scalar arrives as its class, and an Int, Float or Boolean as the primitive too; a scalar with no
-- known class has no exact row. An enum arrives as its name, a String, or as a constant of whatever
-- enum class takes it; an input object as whatever class it is built into. Any value arrives as an
-- Object, and an input object as the delivered Map, which take it untyped. The federation
-- vocabulary's scalars and enums, which another stage writes, are handed to no parameter.
SELECT sc.graph_name,
       sc.type_name,
       'SCALAR' AS type_kind,
       'EXACT' AS arrival_kind,
       sc.java_class AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_scalar_class sc
 WHERE sc.graph_name = ?1
UNION ALL
SELECT sc.graph_name,
       sc.type_name,
       'SCALAR' AS type_kind,
       'EXACT' AS arrival_kind,
       b.primitive AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_scalar_class sc
  JOIN (VALUES ('Int', 'int'), ('Float', 'double'), ('Boolean', 'boolean')) b (scalar, primitive)
    ON b.scalar = sc.type_name
 WHERE sc.graph_name = ?1
UNION ALL
SELECT t.graph_name,
       t.type_name,
       'ENUM' AS type_kind,
       'EXACT' AS arrival_kind,
       'java.lang.String' AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_type t
 WHERE t.graph_name = ?1 AND (t.kind = 'ENUM' AND t.origin <> 'FEDERATION')
UNION ALL
SELECT t.graph_name,
       t.type_name,
       t.kind AS type_kind,
       'ANY_NON_JDK' AS arrival_kind,
       CAST(NULL AS VARCHAR) AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_type t
 WHERE t.graph_name = ?1 AND (t.kind IN ('ENUM', 'INPUT_OBJECT') AND t.origin <> 'FEDERATION')
UNION ALL
SELECT t.graph_name,
       t.type_name,
       t.kind AS type_kind,
       'UNTYPED' AS arrival_kind,
       'java.lang.Object' AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_type t
 WHERE t.graph_name = ?1 AND (t.kind IN ('SCALAR', 'ENUM', 'INPUT_OBJECT') AND t.origin <> 'FEDERATION')
UNION ALL
SELECT t.graph_name,
       t.type_name,
       'INPUT_OBJECT' AS type_kind,
       'UNTYPED' AS arrival_kind,
       'java.util.Map' AS arrival_class, CAST(?2 AS TIMESTAMP) AS touched_at
  FROM graphitron_type t
 WHERE t.graph_name = ?1 AND (t.kind = 'INPUT_OBJECT' AND t.origin <> 'FEDERATION')
