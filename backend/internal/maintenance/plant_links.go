package maintenance

import (
	"context"
	"fmt"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"

	"github.com/matheusantiquera/garden-manager/backend/domain"
)

// dbtx abstrai *pgxpool.Pool e pgx.Tx para reaproveitar as consultas dentro e
// fora de transações.
type dbtx interface {
	Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error)
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

// plantLink descreve a tabela de ligação entre um item (agendamento ou
// execução) e as plantas dele. Os nomes são constantes do pacote, nunca
// entrada do usuário.
type plantLink struct {
	table      string // tabela de ligação
	itemColumn string // coluna com o id do item
}

var (
	schedulePlants = plantLink{table: "maintenance_schedule_plants", itemColumn: "schedule_id"}
	logPlants      = plantLink{table: "maintenance_log_plants", itemColumn: "log_id"}
)

// hasPlant é o filtro "o item m tem a planta do parâmetro $n".
func (l plantLink) hasPlant(param string) string {
	return fmt.Sprintf(`EXISTS (SELECT 1 FROM %s l WHERE l.%s = m.id AND l.plant_id = %s)`, l.table, l.itemColumn, param)
}

// hasPlantActive é o filtro "o item m tem ao menos uma planta com active igual
// ao parâmetro $n".
func (l plantLink) hasPlantActive(param string) string {
	return fmt.Sprintf(`EXISTS (SELECT 1 FROM %s l JOIN plants p ON p.id = l.plant_id WHERE l.%s = m.id AND p.active = %s)`,
		l.table, l.itemColumn, param)
}

// check confere, dentro da transação tx, que todas as plantas são do usuário
// (ErrInvalidPlant) e estão ativas (ErrArchivedPlant). Com itemID (edição),
// aceita as plantas arquivadas que já estão no item. O FOR SHARE impede que
// alguma seja arquivada ou excluída até o commit.
func (l plantLink) check(ctx context.Context, tx pgx.Tx, userID uuid.UUID, plantIDs []uuid.UUID, itemID *uuid.UUID) error {
	query := fmt.Sprintf(`
		SELECT count(*), count(*) FILTER (WHERE active OR linked)
		FROM (
			SELECT p.active,
				$3::uuid IS NOT NULL AND EXISTS (SELECT 1 FROM %s l WHERE l.%s = $3 AND l.plant_id = p.id) AS linked
			FROM plants p
			WHERE p.id = ANY($1) AND p.user_id = $2
			FOR SHARE OF p
		) owned`, l.table, l.itemColumn)

	var found, allowed int
	if err := tx.QueryRow(ctx, query, plantIDs, userID, itemID).Scan(&found, &allowed); err != nil {
		return fmt.Errorf("conferindo plantas da manutenção: %w", err)
	}
	switch {
	case found < len(plantIDs):
		return ErrInvalidPlant
	case allowed < found:
		return ErrArchivedPlant
	}
	return nil
}

// set faz do item itemID ter exatamente as plantas plantIDs: insere as novas
// antes de apagar as que saíram, para o item nunca ficar sem plantas.
func (l plantLink) set(ctx context.Context, tx pgx.Tx, itemID uuid.UUID, plantIDs []uuid.UUID) error {
	insert := fmt.Sprintf(`
		INSERT INTO %s (%s, plant_id)
		SELECT $1, unnest($2::uuid[])
		ON CONFLICT DO NOTHING`, l.table, l.itemColumn)
	if _, err := tx.Exec(ctx, insert, itemID, plantIDs); err != nil {
		return fmt.Errorf("ligando plantas à manutenção: %w", err)
	}

	remove := fmt.Sprintf(`DELETE FROM %s WHERE %s = $1 AND plant_id <> ALL($2::uuid[])`, l.table, l.itemColumn)
	if _, err := tx.Exec(ctx, remove, itemID, plantIDs); err != nil {
		return fmt.Errorf("desligando plantas da manutenção: %w", err)
	}
	return nil
}

// load busca as plantas dos itens itemIDs, com o nome de exibição (apelido,
// nome popular principal ou nome científico, como plant.DisplayName),
// ordenadas pelo nome.
func (l plantLink) load(ctx context.Context, q dbtx, itemIDs []uuid.UUID) (map[uuid.UUID][]domain.MaintenancePlant, error) {
	byItem := make(map[uuid.UUID][]domain.MaintenancePlant, len(itemIDs))
	if len(itemIDs) == 0 {
		return byItem, nil
	}

	query := fmt.Sprintf(`
		SELECT l.%s, p.id, coalesce(p.nickname, cn.name, sp.scientific_name, '') AS display_name
		FROM %s l
		JOIN plants p ON p.id = l.plant_id
		LEFT JOIN species sp ON sp.id = p.species_id
		LEFT JOIN species_common_names cn ON cn.species_id = sp.id AND cn.is_primary
		WHERE l.%s = ANY($1)
		ORDER BY display_name, p.id`, l.itemColumn, l.table, l.itemColumn)

	rows, err := q.Query(ctx, query, itemIDs)
	if err != nil {
		return nil, fmt.Errorf("buscando plantas das manutenções: %w", err)
	}
	defer rows.Close()

	for rows.Next() {
		var itemID uuid.UUID
		var p domain.MaintenancePlant
		if err := rows.Scan(&itemID, &p.ID, &p.DisplayName); err != nil {
			return nil, fmt.Errorf("lendo planta da manutenção: %w", err)
		}
		byItem[itemID] = append(byItem[itemID], p)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("buscando plantas das manutenções: %w", err)
	}

	return byItem, nil
}
