-- The slots the resolved handle class declares itself. declaring_class = class_name keeps the
-- accessors a jOOQ record handle's generated class declares and not the Record API beneath them; the
-- classpath reading writes only those for a handle class, but the rule belongs to this relation and
-- not to how the reading reached it. The slot is the accessor the member is read through, so what
-- reading it yields is the slot's, not a copy held here.
SELECT handle.graph_name, slot.slot_name AS member_name, slot.source_name, slot.class_name,
       slot.method_name, slot.descriptor
  FROM graphitron_session_handle handle
  JOIN code_read_slot slot
    ON slot.source_name = handle.source_name AND slot.class_name = handle.class_name
 WHERE handle.graph_name = ?1 AND (slot.declaring_class = slot.class_name)
