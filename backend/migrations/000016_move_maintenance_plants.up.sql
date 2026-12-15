-- Migração de dados: leva o plant_id de agendamentos e registros para as
-- tabelas de ligação da 000015, antes de a 000017 remover a coluna.
--
-- Só mexe em dados que já existiam. Depois de aplicada em produção (versão 17
-- ou maior), estes arquivos podem ser apagados: bancos novos rodam 000015 e
-- 000017 sem ela, e o golang-migrate só exige o arquivo da versão atual.

-- Cada agendamento tinha uma planta.
INSERT INTO maintenance_schedule_plants (schedule_id, plant_id)
SELECT id, plant_id FROM maintenance_schedules;

-- Registros gravados juntos pela rota de várias plantas (uma linha por planta,
-- na mesma transação e portanto com o mesmo created_at) viram um registro só,
-- o de menor id, com todas as plantas. Os demais ficam com a planta que tinham.
WITH grouped AS (
    SELECT id, plant_id,
           first_value(id) OVER (
               PARTITION BY user_id, type_id, performed_at, name, notes, created_from_schedule, created_at
               ORDER BY id
           ) AS keeper
    FROM maintenance_logs
)
INSERT INTO maintenance_log_plants (log_id, plant_id)
SELECT keeper, plant_id FROM grouped
ON CONFLICT DO NOTHING;

-- As linhas agrupadas no registro mantido não têm mais ligação e saem.
DELETE FROM maintenance_logs m
WHERE NOT EXISTS (SELECT 1 FROM maintenance_log_plants lp WHERE lp.log_id = m.id);
