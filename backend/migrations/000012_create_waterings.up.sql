-- Regas registradas. É um registro simples, separado das manutenções e sem
-- observações; o dono vem de plants.user_id.
CREATE TABLE waterings (
    id            UUID PRIMARY KEY DEFAULT uuidv7(),
    plant_id      UUID NOT NULL REFERENCES plants(id) ON DELETE CASCADE, -- excluir a planta apaga as regas dela
    performed_at  TIMESTAMPTZ NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Atende às listagens por planta e à busca da última rega de cada planta.
CREATE INDEX waterings_plant_id_performed_at_idx ON waterings (plant_id, performed_at);

-- set_updated_at() foi criada na migration 000001.
CREATE TRIGGER waterings_set_updated_at
    BEFORE UPDATE ON waterings
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at();
