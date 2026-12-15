-- As plantas de agendamentos e registros ficam só nas tabelas de ligação
-- (000015). Os índices de plant_id saem junto com a coluna.
ALTER TABLE maintenance_schedules DROP COLUMN plant_id;
ALTER TABLE maintenance_logs DROP COLUMN plant_id;
