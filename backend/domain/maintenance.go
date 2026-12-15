package domain

import (
	"time"

	"github.com/google/uuid"
)

// MaintenanceType é um procedimento do catálogo de manutenções (rega, poda,
// adubação...). O catálogo é populado por migration.
type MaintenanceType struct {
	ID        uuid.UUID
	Name      string
	CreatedAt time.Time
	UpdatedAt time.Time
}

// MaintenanceStatus é a situação de um agendamento, calculada a partir do
// prazo. Agendamentos executados não aparecem: são excluídos ao registrar a
// execução.
type MaintenanceStatus string

// Situações possíveis de um agendamento.
const (
	MaintenanceStatusPending MaintenanceStatus = "pending" // dentro do prazo
	MaintenanceStatusOverdue MaintenanceStatus = "overdue" // prazo vencido
)

// MaintenancePlant é uma planta ligada a um agendamento ou a uma execução.
type MaintenancePlant struct {
	ID uuid.UUID
	// DisplayName só é preenchido nas leituras do repositório.
	DisplayName string
}

// MaintenanceSchedule é uma manutenção planejada para uma ou mais plantas. Ao
// ser executada, vira um MaintenanceLog e o agendamento é excluído.
type MaintenanceSchedule struct {
	ID     uuid.UUID
	UserID uuid.UUID
	TypeID uuid.UUID
	DueAt  time.Time // prazo para execução
	Name   *string   // nome opcional dado pelo usuário
	Notes  *string

	// Plants são as plantas do agendamento (ao menos uma), hidratadas pela
	// tabela de ligação. Nas escritas, basta o ID de cada uma.
	Plants []MaintenancePlant

	// TypeName só é preenchido nas leituras do repositório (que fazem join).
	TypeName string

	CreatedAt time.Time
	UpdatedAt time.Time
}

// Status calcula a situação do agendamento no instante now.
func (s MaintenanceSchedule) Status(now time.Time) MaintenanceStatus {
	if s.DueAt.Before(now) {
		return MaintenanceStatusOverdue
	}
	return MaintenanceStatusPending
}

// MaintenanceLog é uma manutenção executada em uma ou mais plantas, a partir
// de um agendamento ou sem planejamento.
type MaintenanceLog struct {
	ID     uuid.UUID
	UserID uuid.UUID
	TypeID uuid.UUID

	// CreatedFromSchedule indica que a execução nasceu de um agendamento
	// (que foi excluído ao registrá-la).
	CreatedFromSchedule bool

	PerformedAt time.Time
	Name        *string // nome opcional dado pelo usuário
	Notes       *string

	// Plants são as plantas da execução (ao menos uma), como em
	// MaintenanceSchedule.Plants.
	Plants []MaintenancePlant

	// TypeName só é preenchido nas leituras do repositório.
	TypeName string

	CreatedAt time.Time
	UpdatedAt time.Time
}

// PlantIDs devolve os IDs de plants, na mesma ordem.
func PlantIDs(plants []MaintenancePlant) []uuid.UUID {
	ids := make([]uuid.UUID, 0, len(plants))
	for _, p := range plants {
		ids = append(ids, p.ID)
	}
	return ids
}
