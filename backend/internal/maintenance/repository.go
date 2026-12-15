package maintenance

import (
	"context"
	"time"

	"github.com/google/uuid"

	"github.com/matheusantiquera/garden-manager/backend/domain"
)

// TypeRepository dá acesso ao catálogo de tipos de manutenção (somente
// leitura; o catálogo é populado por migration).
type TypeRepository interface {
	// List retorna todos os tipos, ordenados por nome.
	List(ctx context.Context) ([]domain.MaintenanceType, error)
	FindByID(ctx context.Context, id uuid.UUID) (domain.MaintenanceType, error)
}

// ScheduleFilter reúne os filtros da listagem de agendamentos. Filtros nulos
// não restringem o resultado.
type ScheduleFilter struct {
	// PlantID traz os agendamentos que têm essa planta.
	PlantID *uuid.UUID
	TypeID  *uuid.UUID
	Status  *domain.MaintenanceStatus
	DueFrom *time.Time
	DueTo   *time.Time
	// PlantActive traz os agendamentos com ao menos uma planta ativa (true)
	// ou ao menos uma arquivada (false).
	PlantActive *bool
}

// ScheduleRepository dá acesso aos agendamentos. Todas as operações recebem
// o ID do usuário dono, para que um usuário nunca enxergue registros de
// outro. As leituras (e o retorno de Create e Update) já trazem o nome do
// tipo e as plantas com o nome de exibição, ordenadas pelo nome.
//
// Create e Update conferem as plantas (schedule.Plants, sem repetidas) na
// mesma transação da gravação: ErrInvalidPlant se alguma não for do usuário e
// ErrArchivedPlant se alguma estiver arquivada. No Update, plantas arquivadas
// que já estavam no agendamento são aceitas.
type ScheduleRepository interface {
	Create(ctx context.Context, schedule domain.MaintenanceSchedule) (domain.MaintenanceSchedule, error)
	FindByID(ctx context.Context, userID, id uuid.UUID) (domain.MaintenanceSchedule, error)
	// List retorna uma página de agendamentos do usuário, ordenada pelo
	// prazo, e o total que atende aos filtros (ignorando a paginação).
	List(ctx context.Context, userID uuid.UUID, filter ScheduleFilter, limit, offset int) ([]domain.MaintenanceSchedule, int, error)
	// Update substitui tipo, prazo, nome, observações e plantas.
	Update(ctx context.Context, schedule domain.MaintenanceSchedule) (domain.MaintenanceSchedule, error)
	Delete(ctx context.Context, userID, id uuid.UUID) error
}

// LogFilter reúne os filtros da listagem de execuções. Filtros nulos não
// restringem o resultado.
type LogFilter struct {
	// PlantID traz as execuções que têm essa planta.
	PlantID       *uuid.UUID
	TypeID        *uuid.UUID
	PerformedFrom *time.Time
	PerformedTo   *time.Time
	// PlantActive traz as execuções com ao menos uma planta ativa (true) ou
	// ao menos uma arquivada (false).
	PlantActive *bool
}

// LogRepository dá acesso às execuções, com as mesmas garantias de
// ScheduleRepository, inclusive na conferência das plantas.
type LogRepository interface {
	Create(ctx context.Context, log domain.MaintenanceLog) (domain.MaintenanceLog, error)
	// CreateFromSchedule grava a execução e exclui o agendamento scheduleID
	// do mesmo usuário, numa única transação. Retorna ErrInvalidSchedule se
	// o agendamento não existir mais (por exemplo, se já foi executado).
	CreateFromSchedule(ctx context.Context, log domain.MaintenanceLog, scheduleID uuid.UUID) (domain.MaintenanceLog, error)
	FindByID(ctx context.Context, userID, id uuid.UUID) (domain.MaintenanceLog, error)
	// List retorna uma página de execuções do usuário, da mais recente para a
	// mais antiga, e o total que atende aos filtros.
	List(ctx context.Context, userID uuid.UUID, filter LogFilter, limit, offset int) ([]domain.MaintenanceLog, int, error)
	// Update substitui tipo, data, nome, observações e plantas;
	// created_from_schedule não muda.
	Update(ctx context.Context, log domain.MaintenanceLog) (domain.MaintenanceLog, error)
	Delete(ctx context.Context, userID, id uuid.UUID) error
}

// rowScanner abstrai pgx.Row e pgx.Rows para reaproveitar as funções de scan.
type rowScanner interface {
	Scan(dest ...any) error
}
