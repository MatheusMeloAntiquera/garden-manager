package maintenance

import (
	"context"
	"errors"
	"fmt"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/matheusantiquera/garden-manager/backend/domain"
)

type postgresLogRepository struct {
	pool *pgxpool.Pool
}

// NewLogRepository cria um LogRepository baseado em Postgres via pgx.
func NewLogRepository(pool *pgxpool.Pool) LogRepository {
	return &postgresLogRepository{pool: pool}
}

// logColumns e logJoins montam a execução junto com o nome do tipo; as
// plantas vêm de logPlants.load. Exigem o alias m para a tabela de execuções.
const (
	logColumns = `
		m.id, m.user_id, m.type_id, m.created_from_schedule, m.performed_at, m.name, m.notes,
		m.created_at, m.updated_at,
		mt.name`

	logJoins = `
		JOIN maintenance_types mt ON mt.id = m.type_id`
)

func (r *postgresLogRepository) Create(ctx context.Context, log domain.MaintenanceLog) (domain.MaintenanceLog, error) {
	return r.create(ctx, log, nil)
}

func (r *postgresLogRepository) CreateFromSchedule(ctx context.Context, log domain.MaintenanceLog, scheduleID uuid.UUID) (domain.MaintenanceLog, error) {
	return r.create(ctx, log, &scheduleID)
}

// create grava a execução e as plantas numa transação. Com scheduleID, exclui
// antes o agendamento executado.
func (r *postgresLogRepository) create(ctx context.Context, log domain.MaintenanceLog, scheduleID *uuid.UUID) (domain.MaintenanceLog, error) {
	tx, err := r.pool.Begin(ctx)
	if err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("iniciando transação: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck // sem efeito depois do Commit

	if scheduleID != nil {
		// Excluir primeiro trava o agendamento: duas execuções simultâneas do
		// mesmo agendamento não passam as duas daqui.
		tag, err := tx.Exec(ctx, `DELETE FROM maintenance_schedules WHERE id = $1 AND user_id = $2`, *scheduleID, log.UserID)
		if err != nil {
			return domain.MaintenanceLog{}, fmt.Errorf("excluindo agendamento executado: %w", err)
		}
		if tag.RowsAffected() == 0 {
			return domain.MaintenanceLog{}, ErrInvalidSchedule
		}
	}

	plantIDs := domain.PlantIDs(log.Plants)
	if err := logPlants.check(ctx, tx, log.UserID, plantIDs, nil); err != nil {
		return domain.MaintenanceLog{}, err
	}

	const query = `
		INSERT INTO maintenance_logs (user_id, type_id, created_from_schedule, performed_at, name, notes)
		VALUES ($1, $2, $3, $4, $5, $6)
		RETURNING id`

	var id uuid.UUID
	err = tx.QueryRow(ctx, query, log.UserID, log.TypeID, log.CreatedFromSchedule, log.PerformedAt, log.Name, log.Notes).Scan(&id)
	if err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("inserindo execução de manutenção: %w", err)
	}

	if err := logPlants.set(ctx, tx, id, plantIDs); err != nil {
		return domain.MaintenanceLog{}, err
	}

	created, err := findLog(ctx, tx, log.UserID, id)
	if err != nil {
		return domain.MaintenanceLog{}, err
	}

	if err := tx.Commit(ctx); err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("confirmando transação: %w", err)
	}

	return created, nil
}

func (r *postgresLogRepository) FindByID(ctx context.Context, userID, id uuid.UUID) (domain.MaintenanceLog, error) {
	return findLog(ctx, r.pool, userID, id)
}

// findLog busca a execução com o tipo e as plantas.
func findLog(ctx context.Context, q dbtx, userID, id uuid.UUID) (domain.MaintenanceLog, error) {
	const query = `
		SELECT ` + logColumns + `
		FROM maintenance_logs m ` + logJoins + `
		WHERE m.id = $1 AND m.user_id = $2`

	log, err := scanLog(q.QueryRow(ctx, query, id, userID))
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return domain.MaintenanceLog{}, ErrLogNotFound
		}
		return domain.MaintenanceLog{}, fmt.Errorf("buscando execução de manutenção por id: %w", err)
	}

	plants, err := logPlants.load(ctx, q, []uuid.UUID{id})
	if err != nil {
		return domain.MaintenanceLog{}, err
	}
	log.Plants = plants[id]

	return log, nil
}

// logListFilter é o WHERE compartilhado por List e pelo count.
var logListFilter = `
	WHERE m.user_id = $1
	AND ($2::uuid IS NULL OR ` + logPlants.hasPlant("$2") + `)
	AND ($3::uuid IS NULL OR m.type_id = $3)
	AND ($4::timestamptz IS NULL OR m.performed_at >= $4)
	AND ($5::timestamptz IS NULL OR m.performed_at <= $5)
	AND ($6::bool IS NULL OR ` + logPlants.hasPlantActive("$6") + `)`

func (r *postgresLogRepository) List(ctx context.Context, userID uuid.UUID, filter LogFilter, limit, offset int) ([]domain.MaintenanceLog, int, error) {
	args := []any{userID, filter.PlantID, filter.TypeID, filter.PerformedFrom, filter.PerformedTo, filter.PlantActive}

	var total int
	if err := r.pool.QueryRow(ctx, `SELECT count(*) FROM maintenance_logs m`+logListFilter, args...).Scan(&total); err != nil {
		return nil, 0, fmt.Errorf("contando execuções de manutenção: %w", err)
	}

	query := `
		SELECT ` + logColumns + `
		FROM maintenance_logs m ` + logJoins + logListFilter + `
		ORDER BY m.performed_at DESC, m.created_at DESC
		LIMIT $7 OFFSET $8`

	rows, err := r.pool.Query(ctx, query, append(args, limit, offset)...)
	if err != nil {
		return nil, 0, fmt.Errorf("listando execuções de manutenção: %w", err)
	}
	defer rows.Close()

	logs := make([]domain.MaintenanceLog, 0, limit)
	ids := make([]uuid.UUID, 0, limit)
	for rows.Next() {
		log, err := scanLog(rows)
		if err != nil {
			return nil, 0, fmt.Errorf("lendo execução de manutenção: %w", err)
		}
		logs = append(logs, log)
		ids = append(ids, log.ID)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, fmt.Errorf("listando execuções de manutenção: %w", err)
	}
	rows.Close()

	plants, err := logPlants.load(ctx, r.pool, ids)
	if err != nil {
		return nil, 0, err
	}
	for i := range logs {
		logs[i].Plants = plants[logs[i].ID]
	}

	return logs, total, nil
}

func (r *postgresLogRepository) Update(ctx context.Context, log domain.MaintenanceLog) (domain.MaintenanceLog, error) {
	tx, err := r.pool.Begin(ctx)
	if err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("iniciando transação: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck // sem efeito depois do Commit

	// Atualizar primeiro trava a execução e confirma que ela é do usuário.
	const query = `
		UPDATE maintenance_logs
		SET type_id = $3, performed_at = $4, name = $5, notes = $6
		WHERE id = $1 AND user_id = $2`

	tag, err := tx.Exec(ctx, query, log.ID, log.UserID, log.TypeID, log.PerformedAt, log.Name, log.Notes)
	if err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("atualizando execução de manutenção: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return domain.MaintenanceLog{}, ErrLogNotFound
	}

	plantIDs := domain.PlantIDs(log.Plants)
	if err := logPlants.check(ctx, tx, log.UserID, plantIDs, &log.ID); err != nil {
		return domain.MaintenanceLog{}, err
	}
	if err := logPlants.set(ctx, tx, log.ID, plantIDs); err != nil {
		return domain.MaintenanceLog{}, err
	}

	updated, err := findLog(ctx, tx, log.UserID, log.ID)
	if err != nil {
		return domain.MaintenanceLog{}, err
	}

	if err := tx.Commit(ctx); err != nil {
		return domain.MaintenanceLog{}, fmt.Errorf("confirmando transação: %w", err)
	}

	return updated, nil
}

func (r *postgresLogRepository) Delete(ctx context.Context, userID, id uuid.UUID) error {
	tag, err := r.pool.Exec(ctx, `DELETE FROM maintenance_logs WHERE id = $1 AND user_id = $2`, id, userID)
	if err != nil {
		return fmt.Errorf("excluindo execução de manutenção: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return ErrLogNotFound
	}

	return nil
}

// scanLog lê as colunas de logColumns.
func scanLog(row rowScanner) (domain.MaintenanceLog, error) {
	var l domain.MaintenanceLog
	err := row.Scan(
		&l.ID, &l.UserID, &l.TypeID, &l.CreatedFromSchedule, &l.PerformedAt, &l.Name, &l.Notes,
		&l.CreatedAt, &l.UpdatedAt,
		&l.TypeName,
	)
	return l, err
}
