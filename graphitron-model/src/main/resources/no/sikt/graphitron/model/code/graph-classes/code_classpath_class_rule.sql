-- The classpath's entries declaring the name, and none ranked ahead of this one. The anti-join
-- probes code_class's key with each of the classpath's entries, which is a seek per entry rather
-- than a scan.
SELECT e.classpath_id,
       c.class_name,
       c.source_name,
       CAST(FALSE AS BOOLEAN) AS is_jooq_record,
       CAST(NULL AS VARCHAR) AS unread_supertype_name
  FROM code_classpath_entry e
  JOIN code_class c ON c.source_name = e.source_name
 WHERE e.classpath_id = ?1 AND (NOT EXISTS (SELECT 1 FROM code_classpath_entry ae
                     JOIN code_class ac ON ac.source_name = ae.source_name AND ac.class_name = c.class_name
                    WHERE ae.classpath_id = e.classpath_id AND ae.rank < e.rank))
