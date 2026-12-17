-- Every name the entry ?1's classes offer their members under, with how many members of the class
-- that name reaches: above one where a class spells one property twice, a record component beside
-- a getter or getX beside isX.
SELECT s.source_name,
       s.class_name,
       s.slot_name,
       COUNT(*) AS reach
  FROM code_read_slot s
 WHERE s.source_name = ?1
 GROUP BY s.source_name, s.class_name, s.slot_name
