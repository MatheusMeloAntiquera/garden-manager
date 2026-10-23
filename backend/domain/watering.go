package domain

import (
	"time"

	"github.com/google/uuid"
)

// Watering é uma rega registrada em uma planta. O dono é o dono da planta.
type Watering struct {
	ID          uuid.UUID
	PlantID     uuid.UUID
	PerformedAt time.Time

	// PlantName só é preenchido nas leituras do repositório (que fazem join).
	PlantName string

	CreatedAt time.Time
	UpdatedAt time.Time
}
