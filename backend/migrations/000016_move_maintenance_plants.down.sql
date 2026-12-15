-- Volta para uma linha por planta. A down da 000017 já recriou plant_id com a
-- primeira planta de cada item; as demais plantas viram cópias do item.
INSERT INTO maintenance_schedules (user_id, plant_id, type_id, due_at, name, notes, created_at, updated_at)
SELECT s.user_id, sp.plant_id, s.type_id, s.due_at, s.name, s.notes, s.created_at, s.updated_at
FROM maintenance_schedules s
JOIN maintenance_schedule_plants sp ON sp.schedule_id = s.id
WHERE sp.plant_id <> s.plant_id;

INSERT INTO maintenance_logs (user_id, plant_id, type_id, created_from_schedule, performed_at, name, notes, created_at, updated_at)
SELECT m.user_id, lp.plant_id, m.type_id, m.created_from_schedule, m.performed_at, m.name, m.notes, m.created_at, m.updated_at
FROM maintenance_logs m
JOIN maintenance_log_plants lp ON lp.log_id = m.id
WHERE lp.plant_id <> m.plant_id;

DELETE FROM maintenance_schedule_plants;
DELETE FROM maintenance_log_plants;
