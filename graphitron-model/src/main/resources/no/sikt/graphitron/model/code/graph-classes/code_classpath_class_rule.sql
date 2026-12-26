-- The classpath's entries declaring the name, and none ranked ahead of this one.
SELECT r.classpath_id,
       r.class_name,
       r.source_name,
       CAST(FALSE AS BOOLEAN) AS is_jooq_record,
       CAST(NULL AS VARCHAR) AS unread_supertype_name
  FROM (SELECT e.classpath_id, c.class_name, c.source_name,
               RANK() OVER (PARTITION BY c.class_name ORDER BY e.rank) AS place
          FROM code_classpath_entry e
          JOIN code_class c ON c.source_name = e.source_name
         WHERE e.classpath_id = ?1) r
 WHERE r.place = 1
