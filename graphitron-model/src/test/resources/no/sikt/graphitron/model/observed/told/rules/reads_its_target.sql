SELECT s.x FROM source s WHERE s.g = ?1 AND NOT EXISTS (SELECT 1 FROM target t WHERE t.x = s.x)
