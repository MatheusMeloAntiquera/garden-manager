-- Plantas de cada agendamento e de cada registro de manutenção: um item passa
-- a ter uma ou mais plantas. As tabelas guardam só a ligação; o dono continua
-- em user_id do item. A coluna plant_id dos itens é migrada pela 000016 e
-- removida pela 000017.
CREATE TABLE maintenance_schedule_plants (
    schedule_id  UUID NOT NULL REFERENCES maintenance_schedules(id) ON DELETE CASCADE,
    plant_id     UUID NOT NULL REFERENCES plants(id) ON DELETE CASCADE,
    PRIMARY KEY (schedule_id, plant_id)
);

-- Atende ao filtro por planta e à listagem de agendamentos de uma planta.
CREATE INDEX maintenance_schedule_plants_plant_id_idx ON maintenance_schedule_plants (plant_id);

CREATE TABLE maintenance_log_plants (
    log_id    UUID NOT NULL REFERENCES maintenance_logs(id) ON DELETE CASCADE,
    plant_id  UUID NOT NULL REFERENCES plants(id) ON DELETE CASCADE,
    PRIMARY KEY (log_id, plant_id)
);

-- Atende ao filtro por planta e ao histórico de uma planta.
CREATE INDEX maintenance_log_plants_plant_id_idx ON maintenance_log_plants (plant_id);
