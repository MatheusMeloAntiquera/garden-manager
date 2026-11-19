package watering

import (
	"context"
	"errors"
	"time"

	"github.com/google/uuid"

	"github.com/matheusantiquera/garden-manager/backend/domain"
	"github.com/matheusantiquera/garden-manager/backend/internal/plant"
	"github.com/matheusantiquera/garden-manager/backend/pkg/datetime"
	"github.com/matheusantiquera/garden-manager/backend/pkg/validator"
)

// Service implementa as regras de negócio de regas. Todas as operações atuam
// apenas sobre as regas das plantas do usuário informado.
type Service interface {
	Create(ctx context.Context, userID uuid.UUID, input CreateInput) (WateringResponse, error)
	// CreateBatch registra a mesma data de rega para várias plantas, tudo ou
	// nada: com uma planta inválida (ErrInvalidPlant) ou arquivada
	// (ErrArchivedPlant), nenhuma rega é gravada.
	CreateBatch(ctx context.Context, userID uuid.UUID, input CreateBatchInput) (BatchResponse, error)
	Get(ctx context.Context, userID, id uuid.UUID) (WateringResponse, error)
	List(ctx context.Context, userID uuid.UUID, input ListInput) (ListResponse, error)
	// ListPlant lista as regas de uma planta, retornando
	// plant.ErrPlantNotFound se ela não existir ou for de outro usuário.
	ListPlant(ctx context.Context, userID, plantID uuid.UUID, input ListInput) (ListResponse, error)
	// Update e Delete retornam ErrArchivedPlantReadOnly se a planta da rega
	// estiver arquivada: as regas dela são somente leitura.
	Update(ctx context.Context, userID, id uuid.UUID, input UpdateInput) (WateringResponse, error)
	Delete(ctx context.Context, userID, id uuid.UUID) error
	// ListStatus retorna a última rega de cada planta ativa do usuário,
	// começando pelas nunca regadas e pelas regadas há mais tempo.
	ListStatus(ctx context.Context, userID uuid.UUID) (StatusListResponse, error)
}

// PlantFinder é a parte do repositório de plantas usada para conferir que a
// planta informada pertence ao usuário. Satisfeita por plant.Repository.
type PlantFinder interface {
	FindByID(ctx context.Context, userID, id uuid.UUID) (domain.Plant, error)
}

type service struct {
	repo      Repository
	plants    PlantFinder
	validator *validator.Validator
	now       func() time.Time // substituível nos testes
}

// NewService cria o Service de regas.
func NewService(repo Repository, plants PlantFinder, v *validator.Validator) Service {
	return &service{repo: repo, plants: plants, validator: v, now: time.Now}
}

func (s *service) Create(ctx context.Context, userID uuid.UUID, input CreateInput) (WateringResponse, error) {
	if err := s.validator.Struct(input); err != nil {
		return WateringResponse{}, err
	}

	if input.PerformedAt.After(s.now()) {
		return WateringResponse{}, ErrPerformedAtInFuture
	}

	if err := s.checkPlant(ctx, userID, *input.PlantID); err != nil {
		return WateringResponse{}, err
	}

	created, err := s.repo.Create(ctx, userID, domain.Watering{
		PlantID:     *input.PlantID,
		PerformedAt: input.PerformedAt.Time,
	})
	if err != nil {
		return WateringResponse{}, err
	}

	return s.Get(ctx, userID, created.ID)
}

func (s *service) CreateBatch(ctx context.Context, userID uuid.UUID, input CreateBatchInput) (BatchResponse, error) {
	if err := s.validator.Struct(input); err != nil {
		return BatchResponse{}, err
	}

	if input.PerformedAt.After(s.now()) {
		return BatchResponse{}, ErrPerformedAtInFuture
	}

	created, err := s.repo.CreateBatch(ctx, userID, input.PlantIDs, input.PerformedAt.Time)
	if err != nil {
		return BatchResponse{}, err
	}

	data := make([]WateringResponse, 0, len(created))
	for _, watering := range created {
		data = append(data, NewWateringResponse(watering))
	}

	return BatchResponse{Data: data}, nil
}

func (s *service) Get(ctx context.Context, userID, id uuid.UUID) (WateringResponse, error) {
	watering, err := s.repo.FindByID(ctx, userID, id)
	if err != nil {
		return WateringResponse{}, err
	}
	return NewWateringResponse(watering), nil
}

func (s *service) List(ctx context.Context, userID uuid.UUID, input ListInput) (ListResponse, error) {
	params := input.Normalize()

	waterings, total, err := s.repo.List(ctx, userID, Filter{
		PlantID:       input.PlantID,
		PerformedFrom: timeOf(input.PerformedFrom),
		PerformedTo:   timeOf(input.PerformedTo),
		PlantActive:   input.PlantActive,
	}, params.PageSize, params.Offset())
	if err != nil {
		return ListResponse{}, err
	}

	data := make([]WateringResponse, 0, len(waterings))
	for _, watering := range waterings {
		data = append(data, NewWateringResponse(watering))
	}

	return ListResponse{Data: data, Page: params.Page, PageSize: params.PageSize, Total: total}, nil
}

func (s *service) ListPlant(ctx context.Context, userID, plantID uuid.UUID, input ListInput) (ListResponse, error) {
	if _, err := s.plants.FindByID(ctx, userID, plantID); err != nil {
		return ListResponse{}, err
	}

	input.PlantID = &plantID
	return s.List(ctx, userID, input)
}

func (s *service) Update(ctx context.Context, userID, id uuid.UUID, input UpdateInput) (WateringResponse, error) {
	if err := s.validator.Struct(input); err != nil {
		return WateringResponse{}, err
	}

	if input.PerformedAt.After(s.now()) {
		return WateringResponse{}, ErrPerformedAtInFuture
	}

	if err := s.checkWritable(ctx, userID, id); err != nil {
		return WateringResponse{}, err
	}

	updated, err := s.repo.Update(ctx, userID, domain.Watering{
		ID:          id,
		PerformedAt: input.PerformedAt.Time,
	})
	if err != nil {
		return WateringResponse{}, err
	}

	return s.Get(ctx, userID, updated.ID)
}

func (s *service) Delete(ctx context.Context, userID, id uuid.UUID) error {
	if err := s.checkWritable(ctx, userID, id); err != nil {
		return err
	}
	return s.repo.Delete(ctx, userID, id)
}

func (s *service) ListStatus(ctx context.Context, userID uuid.UUID) (StatusListResponse, error) {
	views, err := s.repo.ListPlantStatus(ctx, userID)
	if err != nil {
		return StatusListResponse{}, err
	}

	data := make([]PlantStatusResponse, 0, len(views))
	for _, v := range views {
		data = append(data, NewPlantStatusResponse(v))
	}

	return StatusListResponse{Data: data}, nil
}

// checkPlant confere que a planta pertence ao usuário e está ativa: planta
// arquivada não aceita regas novas.
func (s *service) checkPlant(ctx context.Context, userID, plantID uuid.UUID) error {
	p, err := s.plants.FindByID(ctx, userID, plantID)
	if err != nil {
		if errors.Is(err, plant.ErrPlantNotFound) {
			return ErrInvalidPlant
		}
		return err
	}
	if !p.Active {
		return ErrArchivedPlant
	}
	return nil
}

// checkWritable confere que a rega existe, é de uma planta do usuário
// (ErrWateringNotFound caso contrário) e que essa planta está ativa: as regas
// de planta arquivada são somente leitura.
func (s *service) checkWritable(ctx context.Context, userID, id uuid.UUID) error {
	watering, err := s.repo.FindByID(ctx, userID, id)
	if err != nil {
		return err
	}

	p, err := s.plants.FindByID(ctx, userID, watering.PlantID)
	if err != nil {
		return err
	}
	if !p.Active {
		return ErrArchivedPlantReadOnly
	}
	return nil
}

// timeOf converte um filtro de data opcional em *time.Time.
func timeOf(d *datetime.LocalDateTime) *time.Time {
	if d == nil {
		return nil
	}
	return &d.Time
}
