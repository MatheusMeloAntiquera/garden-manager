package watering

import (
	"time"

	"github.com/google/uuid"

	"github.com/matheusantiquera/garden-manager/backend/domain"
	"github.com/matheusantiquera/garden-manager/backend/pkg/datetime"
	"github.com/matheusantiquera/garden-manager/backend/pkg/pagination"
)

// CreateInput é o corpo esperado por POST /waterings.
type CreateInput struct {
	PlantID     *uuid.UUID              `json:"plant_id" validate:"required"`
	PerformedAt *datetime.LocalDateTime `json:"performed_at" validate:"required"`
}

// MaxBatchSize é o número máximo de plantas regadas de uma vez em
// POST /waterings/batch.
const MaxBatchSize = 100

// CreateBatchInput é o corpo esperado por POST /waterings/batch: a mesma data
// para todas as plantas, sem repetir planta.
type CreateBatchInput struct {
	PlantIDs    []uuid.UUID             `json:"plant_ids" validate:"required,min=1,max=100,unique"`
	PerformedAt *datetime.LocalDateTime `json:"performed_at" validate:"required"`
}

// UpdateInput é o corpo esperado por PUT /waterings/{id}. A planta da rega não
// pode ser alterada; só a data.
type UpdateInput struct {
	PerformedAt *datetime.LocalDateTime `json:"performed_at" validate:"required"`
}

// ListInput reúne os parâmetros de GET /waterings e de
// GET /plants/{id}/waterings.
type ListInput struct {
	pagination.Params
	PlantID       *uuid.UUID
	PerformedFrom *datetime.LocalDateTime
	PerformedTo   *datetime.LocalDateTime
	// PlantActive restringe a plantas ativas (true) ou arquivadas (false).
	PlantActive *bool
}

// PlantWateringView é a situação de rega de uma planta: a referência da planta
// e a data da última rega, calculada na consulta. Fica fora de domain porque
// não é gravada e só existe nas leituras.
type PlantWateringView struct {
	PlantID   uuid.UUID
	PlantName string
	// LastWateredAt é nil quando a planta nunca foi regada.
	LastWateredAt *time.Time
}

// PlantRef é o resumo da planta dentro das respostas de regas.
type PlantRef struct {
	ID          uuid.UUID `json:"id"`
	DisplayName string    `json:"display_name"`
}

// WateringResponse é a representação pública de uma rega.
type WateringResponse struct {
	ID          uuid.UUID              `json:"id"`
	Plant       PlantRef               `json:"plant"`
	PerformedAt datetime.LocalDateTime `json:"performed_at"`
	CreatedAt   time.Time              `json:"created_at"`
	UpdatedAt   time.Time              `json:"updated_at"`
}

// NewWateringResponse converte um domain.Watering em WateringResponse.
func NewWateringResponse(w domain.Watering) WateringResponse {
	return WateringResponse{
		ID:          w.ID,
		Plant:       PlantRef{ID: w.PlantID, DisplayName: w.PlantName},
		PerformedAt: datetime.New(w.PerformedAt),
		CreatedAt:   w.CreatedAt,
		UpdatedAt:   w.UpdatedAt,
	}
}

// ListResponse é o corpo das listagens paginadas de regas.
type ListResponse struct {
	Data     []WateringResponse `json:"data"`
	Page     int                `json:"page"`
	PageSize int                `json:"page_size"`
	Total    int                `json:"total"`
}

// BatchResponse é o corpo retornado por POST /waterings/batch: as regas
// criadas, na ordem de plant_ids.
type BatchResponse struct {
	Data []WateringResponse `json:"data"`
}

// PlantStatusResponse é a situação de rega de uma planta.
type PlantStatusResponse struct {
	Plant         PlantRef                `json:"plant"`
	LastWateredAt *datetime.LocalDateTime `json:"last_watered_at"` // null quando a planta nunca foi regada
}

// NewPlantStatusResponse converte um PlantWateringView em PlantStatusResponse.
func NewPlantStatusResponse(v PlantWateringView) PlantStatusResponse {
	resp := PlantStatusResponse{Plant: PlantRef{ID: v.PlantID, DisplayName: v.PlantName}}
	if v.LastWateredAt != nil {
		last := datetime.New(*v.LastWateredAt)
		resp.LastWateredAt = &last
	}
	return resp
}

// StatusListResponse é o corpo retornado por GET /watering-status.
type StatusListResponse struct {
	Data []PlantStatusResponse `json:"data"`
}
