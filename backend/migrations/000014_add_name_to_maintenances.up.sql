-- Nome opcional para distinguir manutenções do mesmo tipo (ex.: "Adubação
-- orgânica"). Registros existentes ficam sem nome.
ALTER TABLE maintenance_schedules ADD COLUMN name TEXT NULL;
ALTER TABLE maintenance_logs ADD COLUMN name TEXT NULL;
