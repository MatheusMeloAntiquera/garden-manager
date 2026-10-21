-- A rega passou a ter domínio próprio (tabela waterings, migration 000012) e
-- deixa de ser um tipo de manutenção. Agendamentos e execuções do tipo 'Rega'
-- são apagados antes, porque a FK de type_id é ON DELETE RESTRICT.
DELETE FROM maintenance_schedules
WHERE type_id IN (SELECT id FROM maintenance_types WHERE name = 'Rega');

DELETE FROM maintenance_logs
WHERE type_id IN (SELECT id FROM maintenance_types WHERE name = 'Rega');

DELETE FROM maintenance_types
WHERE name = 'Rega';
