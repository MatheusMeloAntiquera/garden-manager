-- Recria plant_id com a primeira planta de cada item; as demais plantas do
-- item ficam só nas tabelas de ligação (a 000016, que as desagregava, foi
-- apagada).
ALTER TABLE maintenance_schedules ADD COLUMN plant_id UUID NULL REFERENCES plants(id) ON DELETE CASCADE;
UPDATE maintenance_schedules s
SET plant_id = (SELECT min(sp.plant_id::text)::uuid FROM maintenance_schedule_plants sp WHERE sp.schedule_id = s.id);
DELETE FROM maintenance_schedules WHERE plant_id IS NULL;
ALTER TABLE maintenance_schedules ALTER COLUMN plant_id SET NOT NULL;
CREATE INDEX maintenance_schedules_plant_id_idx ON maintenance_schedules (plant_id);

ALTER TABLE maintenance_logs ADD COLUMN plant_id UUID NULL REFERENCES plants(id) ON DELETE CASCADE;
UPDATE maintenance_logs m
SET plant_id = (SELECT min(lp.plant_id::text)::uuid FROM maintenance_log_plants lp WHERE lp.log_id = m.id);
DELETE FROM maintenance_logs WHERE plant_id IS NULL;
ALTER TABLE maintenance_logs ALTER COLUMN plant_id SET NOT NULL;
CREATE INDEX maintenance_logs_plant_id_idx ON maintenance_logs (plant_id);
