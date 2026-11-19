package watering

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/matheusantiquera/garden-manager/backend/domain"
)

// Filter reúne os filtros da listagem de regas. Filtros nulos não restringem
// o resultado.
type Filter struct {
	PlantID       *uuid.UUID
	PerformedFrom *time.Time
	PerformedTo   *time.Time
	// PlantActive restringe a plantas ativas (true) ou arquivadas (false).
	PlantActive *bool
}

// Repository dá acesso às regas. A tabela waterings não tem user_id: o dono é
// o da planta, e todas as operações filtram por plants.user_id para que um
// usuário nunca enxergue registros de outro.
//
// Create e Update gravam a entidade e devolvem só as colunas da tabela;
// FindByID e List trazem também o nome de exibição da planta.
// ListPlantStatus é uma leitura para a API e devolve PlantWateringView.
type Repository interface {
	// Create grava a rega se a planta for do usuário; caso contrário, retorna
	// ErrInvalidPlant.
	Create(ctx context.Context, userID uuid.UUID, watering domain.Watering) (domain.Watering, error)
	// CreateBatch grava, numa transação, uma rega em performedAt para cada
	// planta de plantIDs (sem repetidos) e as devolve na mesma ordem, com o
	// nome de exibição da planta. Nada é gravado se alguma planta não for do
	// usuário (ErrInvalidPlant) ou estiver arquivada (ErrArchivedPlant).
	CreateBatch(ctx context.Context, userID uuid.UUID, plantIDs []uuid.UUID, performedAt time.Time) ([]domain.Watering, error)
	FindByID(ctx context.Context, userID, id uuid.UUID) (domain.Watering, error)
	// List retorna uma página de regas do usuário, da mais recente para a mais
	// antiga, e o total que atende aos filtros (ignorando a paginação).
	List(ctx context.Context, userID uuid.UUID, filter Filter, limit, offset int) ([]domain.Watering, int, error)
	// Update altera só a data da rega; a planta não muda.
	Update(ctx context.Context, userID uuid.UUID, watering domain.Watering) (domain.Watering, error)
	Delete(ctx context.Context, userID, id uuid.UUID) error
	// ListPlantStatus retorna as plantas ativas do usuário com a data da
	// última rega: primeiro as nunca regadas, depois da rega mais antiga para
	// a mais recente.
	ListPlantStatus(ctx context.Context, userID uuid.UUID) ([]PlantWateringView, error)
}

const (
	// plantSpeciesJoins e plantNameColumn montam o nome de exibição da planta
	// (apelido, nome popular principal ou nome científico, como
	// plant.DisplayName) a partir da tabela plants com o alias p. É o mesmo
	// SQL usado nas manutenções.
	plantSpeciesJoins = `
		LEFT JOIN species sp ON sp.id = p.species_id
		LEFT JOIN species_common_names cn ON cn.species_id = sp.id AND cn.is_primary`

	plantNameColumn = `coalesce(p.nickname, cn.name, sp.scientific_name, '')`

	// wateringTableColumns são as colunas da tabela, lidas por
	// scanWateringRow. Exigem o alias w.
	wateringTableColumns = `w.id, w.plant_id, w.performed_at, w.created_at, w.updated_at`

	// wateringColumns e wateringJoins montam a rega junto com o nome de
	// exibição da planta, lidos por scanWatering. Exigem o alias w.
	wateringColumns = wateringTableColumns + `, ` + plantNameColumn

	wateringJoins = `
		JOIN plants p ON p.id = w.plant_id` + plantSpeciesJoins
)

type postgresRepository struct {
	pool *pgxpool.Pool
}

// NewRepository cria um Repository baseado em Postgres via pgx.
func NewRepository(pool *pgxpool.Pool) Repository {
	return &postgresRepository{pool: pool}
}

func (r *postgresRepository) Create(ctx context.Context, userID uuid.UUID, watering domain.Watering) (domain.Watering, error) {
	// O INSERT ... SELECT só grava se a planta for do usuário.
	const query = `
		INSERT INTO waterings AS w (plant_id, performed_at)
		SELECT p.id, $2
		FROM plants p
		WHERE p.id = $1 AND p.user_id = $3
		RETURNING ` + wateringTableColumns

	created, err := scanWateringRow(r.pool.QueryRow(ctx, query, watering.PlantID, watering.PerformedAt, userID))
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return domain.Watering{}, ErrInvalidPlant
		}
		return domain.Watering{}, fmt.Errorf("inserindo rega: %w", err)
	}

	return created, nil
}

func (r *postgresRepository) CreateBatch(ctx context.Context, userID uuid.UUID, plantIDs []uuid.UUID, performedAt time.Time) ([]domain.Watering, error) {
	tx, err := r.pool.Begin(ctx)
	if err != nil {
		return nil, fmt.Errorf("iniciando transação: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck // sem efeito depois do Commit

	// Confere as plantas antes de gravar para devolver o erro certo. O FOR
	// SHARE impede que uma delas seja arquivada ou excluída até o commit.
	const checkQuery = `
		SELECT count(*), count(*) FILTER (WHERE active)
		FROM (
			SELECT p.active FROM plants p
			WHERE p.id = ANY($1) AND p.user_id = $2
			FOR SHARE
		) owned`

	var found, active int
	if err := tx.QueryRow(ctx, checkQuery, plantIDs, userID).Scan(&found, &active); err != nil {
		return nil, fmt.Errorf("conferindo plantas das regas: %w", err)
	}
	switch {
	case found < len(plantIDs):
		return nil, ErrInvalidPlant
	case active < found:
		return nil, ErrArchivedPlant
	}

	// Insere todas de uma vez e devolve com o nome da planta, na ordem de
	// plantIDs.
	const insertQuery = `
		WITH ids AS (
			SELECT id, ord FROM unnest($1::uuid[]) WITH ORDINALITY AS t(id, ord)
		), w AS (
			INSERT INTO waterings (plant_id, performed_at)
			SELECT id, $2 FROM ids
			RETURNING id, plant_id, performed_at, created_at, updated_at
		)
		SELECT ` + wateringColumns + `
		FROM w ` + wateringJoins + `
		JOIN ids ON ids.id = w.plant_id
		ORDER BY ids.ord`

	rows, err := tx.Query(ctx, insertQuery, plantIDs, performedAt)
	if err != nil {
		return nil, fmt.Errorf("inserindo regas: %w", err)
	}
	created := make([]domain.Watering, 0, len(plantIDs))
	for rows.Next() {
		watering, err := scanWatering(rows)
		if err != nil {
			rows.Close()
			return nil, fmt.Errorf("lendo rega inserida: %w", err)
		}
		created = append(created, watering)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("inserindo regas: %w", err)
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, fmt.Errorf("confirmando transação: %w", err)
	}

	return created, nil
}

func (r *postgresRepository) FindByID(ctx context.Context, userID, id uuid.UUID) (domain.Watering, error) {
	const query = `
		SELECT ` + wateringColumns + `
		FROM waterings w ` + wateringJoins + `
		WHERE w.id = $1 AND p.user_id = $2`

	watering, err := scanWatering(r.pool.QueryRow(ctx, query, id, userID))
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return domain.Watering{}, ErrWateringNotFound
		}
		return domain.Watering{}, fmt.Errorf("buscando rega por id: %w", err)
	}

	return watering, nil
}

// listFilter é o WHERE compartilhado por List e pelo count. Exige o join com
// plants (alias p).
const listFilter = `
	WHERE p.user_id = $1
	AND ($2::uuid IS NULL OR w.plant_id = $2)
	AND ($3::timestamptz IS NULL OR w.performed_at >= $3)
	AND ($4::timestamptz IS NULL OR w.performed_at <= $4)
	AND ($5::bool IS NULL OR p.active = $5)`

func (r *postgresRepository) List(ctx context.Context, userID uuid.UUID, filter Filter, limit, offset int) ([]domain.Watering, int, error) {
	args := []any{userID, filter.PlantID, filter.PerformedFrom, filter.PerformedTo, filter.PlantActive}

	var total int
	const countQuery = `SELECT count(*) FROM waterings w JOIN plants p ON p.id = w.plant_id` + listFilter
	if err := r.pool.QueryRow(ctx, countQuery, args...).Scan(&total); err != nil {
		return nil, 0, fmt.Errorf("contando regas: %w", err)
	}

	const query = `
		SELECT ` + wateringColumns + `
		FROM waterings w ` + wateringJoins + listFilter + `
		ORDER BY w.performed_at DESC, w.created_at DESC
		LIMIT $6 OFFSET $7`

	rows, err := r.pool.Query(ctx, query, append(args, limit, offset)...)
	if err != nil {
		return nil, 0, fmt.Errorf("listando regas: %w", err)
	}
	defer rows.Close()

	waterings := make([]domain.Watering, 0, limit)
	for rows.Next() {
		watering, err := scanWatering(rows)
		if err != nil {
			return nil, 0, fmt.Errorf("lendo rega: %w", err)
		}
		waterings = append(waterings, watering)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, fmt.Errorf("listando regas: %w", err)
	}

	return waterings, total, nil
}

func (r *postgresRepository) Update(ctx context.Context, userID uuid.UUID, watering domain.Watering) (domain.Watering, error) {
	const query = `
		UPDATE waterings AS w
		SET performed_at = $3
		FROM plants p
		WHERE w.id = $1 AND p.id = w.plant_id AND p.user_id = $2
		RETURNING ` + wateringTableColumns

	updated, err := scanWateringRow(r.pool.QueryRow(ctx, query, watering.ID, userID, watering.PerformedAt))
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return domain.Watering{}, ErrWateringNotFound
		}
		return domain.Watering{}, fmt.Errorf("atualizando rega: %w", err)
	}

	return updated, nil
}

func (r *postgresRepository) Delete(ctx context.Context, userID, id uuid.UUID) error {
	const query = `
		DELETE FROM waterings AS w
		USING plants p
		WHERE w.id = $1 AND p.id = w.plant_id AND p.user_id = $2`

	tag, err := r.pool.Exec(ctx, query, id, userID)
	if err != nil {
		return fmt.Errorf("excluindo rega: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return ErrWateringNotFound
	}

	return nil
}

func (r *postgresRepository) ListPlantStatus(ctx context.Context, userID uuid.UUID) ([]PlantWateringView, error) {
	const query = `
		SELECT p.id, ` + plantNameColumn + ` AS display_name,
			(SELECT max(w.performed_at) FROM waterings w WHERE w.plant_id = p.id) AS last_watered_at
		FROM plants p ` + plantSpeciesJoins + `
		WHERE p.user_id = $1 AND p.active
		ORDER BY last_watered_at ASC NULLS FIRST, display_name, p.id`

	rows, err := r.pool.Query(ctx, query, userID)
	if err != nil {
		return nil, fmt.Errorf("listando situação de rega das plantas: %w", err)
	}
	defer rows.Close()

	views := make([]PlantWateringView, 0)
	for rows.Next() {
		var v PlantWateringView
		if err := rows.Scan(&v.PlantID, &v.PlantName, &v.LastWateredAt); err != nil {
			return nil, fmt.Errorf("lendo situação de rega da planta: %w", err)
		}
		views = append(views, v)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("listando situação de rega das plantas: %w", err)
	}

	return views, nil
}

// rowScanner abstrai pgx.Row e pgx.Rows para reaproveitar as funções de scan.
type rowScanner interface {
	Scan(dest ...any) error
}

// scanWateringRow lê as colunas de wateringTableColumns.
func scanWateringRow(row rowScanner) (domain.Watering, error) {
	var w domain.Watering
	err := row.Scan(&w.ID, &w.PlantID, &w.PerformedAt, &w.CreatedAt, &w.UpdatedAt)
	return w, err
}

// scanWatering lê as colunas de wateringColumns.
func scanWatering(row rowScanner) (domain.Watering, error) {
	var w domain.Watering
	err := row.Scan(&w.ID, &w.PlantID, &w.PerformedAt, &w.CreatedAt, &w.UpdatedAt, &w.PlantName)
	return w, err
}
