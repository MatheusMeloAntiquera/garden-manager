-- Reinsere apenas o tipo 'Rega' no catálogo. Os agendamentos e execuções de
-- rega apagados pelo up não voltam.
INSERT INTO maintenance_types (name)
VALUES ('Rega')
ON CONFLICT (name) DO NOTHING;
