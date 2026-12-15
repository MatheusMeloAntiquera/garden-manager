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

type postgresScheduleRepository struct {
	pool *pgxpool.Pool
}

// NewScheduleRepository cria um ScheduleRepository baseado em Postgres via
// pgx.
func NewScheduleRepository(pool *pgxpool.Pool) ScheduleRepository {
	return &postgresScheduleRepository{pool: pool}
}

// scheduleColumns e scheduleJoins montam o agendamento junto com o nome do
// tipo; as plantas vêm de schedulePlants.load. Exigem o alias m para a tabela
// de agendamentos.
const (
	scheduleColumns = `
		m.id, m.user_id, m.type_id, m.due_at, m.name, m.notes, m.created_at, m.updated_at,
		mt.name`

	scheduleJoins = `
		JOIN maintenance_types mt ON mt.id = m.type_id`
)

func (r *postgresScheduleRepository) Create(ctx context.Context, schedule domain.MaintenanceSchedule) (domain.MaintenanceSchedule, error) {
	tx, err := r.pool.Begin(ctx)
	if err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("iniciando transação: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck // sem efeito depois do Commit

	plantIDs := domain.PlantIDs(schedule.Plants)
	if err := schedulePlants.check(ctx, tx, schedule.UserID, plantIDs, nil); err != nil {
		return domain.MaintenanceSchedule{}, err
	}

	const query = `
		INSERT INTO maintenance_schedules (user_id, type_id, due_at, name, notes)
		VALUES ($1, $2, $3, $4, $5)
		RETURNING id`

	var id uuid.UUID
	if err := tx.QueryRow(ctx, query, schedule.UserID, schedule.TypeID, schedule.DueAt, schedule.Name, schedule.Notes).Scan(&id); err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("inserindo agendamento de manutenção: %w", err)
	}

	if err := schedulePlants.set(ctx, tx, id, plantIDs); err != nil {
		return domain.MaintenanceSchedule{}, err
	}

	created, err := findSchedule(ctx, tx, schedule.UserID, id)
	if err != nil {
		return domain.MaintenanceSchedule{}, err
	}

	if err := tx.Commit(ctx); err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("confirmando transação: %w", err)
	}

	return created, nil
}

func (r *postgresScheduleRepository) FindByID(ctx context.Context, userID, id uuid.UUID) (domain.MaintenanceSchedule, error) {
	return findSchedule(ctx, r.pool, userID, id)
}

// findSchedule busca o agendamento com o tipo e as plantas.
func findSchedule(ctx context.Context, q dbtx, userID, id uuid.UUID) (domain.MaintenanceSchedule, error) {
	const query = `
		SELECT ` + scheduleColumns + `
		FROM maintenance_schedules m ` + scheduleJoins + `
		WHERE m.id = $1 AND m.user_id = $2`

	schedule, err := scanSchedule(q.QueryRow(ctx, query, id, userID))
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return domain.MaintenanceSchedule{}, ErrScheduleNotFound
		}
		return domain.MaintenanceSchedule{}, fmt.Errorf("buscando agendamento de manutenção por id: %w", err)
	}

	plants, err := schedulePlants.load(ctx, q, []uuid.UUID{id})
	if err != nil {
		return domain.MaintenanceSchedule{}, err
	}
	schedule.Plants = plants[id]

	return schedule, nil
}

// scheduleListFilter é o WHERE compartilhado por List e pelo count.
var scheduleListFilter = `
	WHERE m.user_id = $1
	AND ($2::uuid IS NULL OR ` + schedulePlants.hasPlant("$2") + `)
	AND ($3::uuid IS NULL OR m.type_id = $3)
	AND ($4::text IS NULL
		OR ($4 = 'overdue' AND m.due_at < now())
		OR ($4 = 'pending' AND m.due_at >= now()))
	AND ($5::timestamptz IS NULL OR m.due_at >= $5)
	AND ($6::timestamptz IS NULL OR m.due_at <= $6)
	AND ($7::bool IS NULL OR ` + schedulePlants.hasPlantActive("$7") + `)`

func (r *postgresScheduleRepository) List(ctx context.Context, userID uuid.UUID, filter ScheduleFilter, limit, offset int) ([]domain.MaintenanceSchedule, int, error) {
	var status *string
	if filter.Status != nil {
		s := string(*filter.Status)
		status = &s
	}
	args := []any{userID, filter.PlantID, filter.TypeID, status, filter.DueFrom, filter.DueTo, filter.PlantActive}

	var total int
	if err := r.pool.QueryRow(ctx, `SELECT count(*) FROM maintenance_schedules m`+scheduleListFilter, args...).Scan(&total); err != nil {
		return nil, 0, fmt.Errorf("contando agendamentos de manutenção: %w", err)
	}

	query := `
		SELECT ` + scheduleColumns + `
		FROM maintenance_schedules m ` + scheduleJoins + scheduleListFilter + `
		ORDER BY m.due_at, m.created_at
		LIMIT $8 OFFSET $9`

	rows, err := r.pool.Query(ctx, query, append(args, limit, offset)...)
	if err != nil {
		return nil, 0, fmt.Errorf("listando agendamentos de manutenção: %w", err)
	}
	defer rows.Close()

	schedules := make([]domain.MaintenanceSchedule, 0, limit)
	ids := make([]uuid.UUID, 0, limit)
	for rows.Next() {
		schedule, err := scanSchedule(rows)
		if err != nil {
			return nil, 0, fmt.Errorf("lendo agendamento de manutenção: %w", err)
		}
		schedules = append(schedules, schedule)
		ids = append(ids, schedule.ID)
	}
	if err := rows.Err(); err != nil {
		return nil, 0, fmt.Errorf("listando agendamentos de manutenção: %w", err)
	}
	rows.Close()

	plants, err := schedulePlants.load(ctx, r.pool, ids)
	if err != nil {
		return nil, 0, err
	}
	for i := range schedules {
		schedules[i].Plants = plants[schedules[i].ID]
	}

	return schedules, total, nil
}

func (r *postgresScheduleRepository) Update(ctx context.Context, schedule domain.MaintenanceSchedule) (domain.MaintenanceSchedule, error) {
	tx, err := r.pool.Begin(ctx)
	if err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("iniciando transação: %w", err)
	}
	defer tx.Rollback(ctx) //nolint:errcheck // sem efeito depois do Commit

	// Atualizar primeiro trava o agendamento e confirma que ele é do usuário.
	const query = `
		UPDATE maintenance_schedules
		SET type_id = $3, due_at = $4, name = $5, notes = $6
		WHERE id = $1 AND user_id = $2`

	tag, err := tx.Exec(ctx, query, schedule.ID, schedule.UserID, schedule.TypeID, schedule.DueAt, schedule.Name, schedule.Notes)
	if err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("atualizando agendamento de manutenção: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return domain.MaintenanceSchedule{}, ErrScheduleNotFound
	}

	plantIDs := domain.PlantIDs(schedule.Plants)
	if err := schedulePlants.check(ctx, tx, schedule.UserID, plantIDs, &schedule.ID); err != nil {
		return domain.MaintenanceSchedule{}, err
	}
	if err := schedulePlants.set(ctx, tx, schedule.ID, plantIDs); err != nil {
		return domain.MaintenanceSchedule{}, err
	}

	updated, err := findSchedule(ctx, tx, schedule.UserID, schedule.ID)
	if err != nil {
		return domain.MaintenanceSchedule{}, err
	}

	if err := tx.Commit(ctx); err != nil {
		return domain.MaintenanceSchedule{}, fmt.Errorf("confirmando transação: %w", err)
	}

	return updated, nil
}

func (r *postgresScheduleRepository) Delete(ctx context.Context, userID, id uuid.UUID) error {
	tag, err := r.pool.Exec(ctx, `DELETE FROM maintenance_schedules WHERE id = $1 AND user_id = $2`, id, userID)
	if err != nil {
		return fmt.Errorf("excluindo agendamento de manutenção: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return ErrScheduleNotFound
	}

	return nil
}

// scanSchedule lê as colunas de scheduleColumns.
func scanSchedule(row rowScanner) (domain.MaintenanceSchedule, error) {
	var s domain.MaintenanceSchedule
	err := row.Scan(
		&s.ID, &s.UserID, &s.TypeID, &s.DueAt, &s.Name, &s.Notes, &s.CreatedAt, &s.UpdatedAt,
		&s.TypeName,
	)
	return s, err
}
