package watering

import (
	"cmp"
	"context"
	"errors"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	validatorpkg "github.com/go-playground/validator/v10"
	"github.com/google/uuid"

	"github.com/matheusantiquera/garden-manager/backend/domain"
	"github.com/matheusantiquera/garden-manager/backend/internal/plant"
	"github.com/matheusantiquera/garden-manager/backend/pkg/datetime"
	"github.com/matheusantiquera/garden-manager/backend/pkg/pagination"
	"github.com/matheusantiquera/garden-manager/backend/pkg/validator"
)

// fixedNow é o "agora" usado pelo service e pelos fakes nos testes.
var fixedNow = time.Date(2026, time.October, 1, 12, 0, 0, 0, time.UTC)

// fakePlants é um PlantFinder em memória.
type fakePlants struct {
	byID map[uuid.UUID]domain.Plant
}

func (f *fakePlants) FindByID(_ context.Context, userID, id uuid.UUID) (domain.Plant, error) {
	p, ok := f.byID[id]
	if !ok || p.UserID != userID {
		return domain.Plant{}, plant.ErrPlantNotFound
	}
	return p, nil
}

// fakeRepo é um Repository em memória que reproduz o join com plants do banco
// real: o dono da rega é o dono da planta.
type fakeRepo struct {
	mu        sync.Mutex
	waterings map[uuid.UUID]domain.Watering
	plants    *fakePlants
}

// owned informa se a rega existe e é de uma planta do usuário; exige f.mu
// travado.
func (f *fakeRepo) owned(userID, id uuid.UUID) (domain.Watering, bool) {
	w, ok := f.waterings[id]
	if !ok || f.plants.byID[w.PlantID].UserID != userID {
		return domain.Watering{}, false
	}
	return w, true
}

func (f *fakeRepo) hydrate(w domain.Watering) domain.Watering {
	w.PlantName = plant.DisplayName(f.plants.byID[w.PlantID])
	return w
}

func (f *fakeRepo) Create(_ context.Context, userID uuid.UUID, w domain.Watering) (domain.Watering, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	if p, ok := f.plants.byID[w.PlantID]; !ok || p.UserID != userID {
		return domain.Watering{}, ErrInvalidPlant
	}
	w.ID = uuid.New()
	w.CreatedAt, w.UpdatedAt = fixedNow, fixedNow
	f.waterings[w.ID] = w
	return w, nil
}

func (f *fakeRepo) CreateBatch(_ context.Context, userID uuid.UUID, plantIDs []uuid.UUID, performedAt time.Time) ([]domain.Watering, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	// Confere tudo antes de gravar, como a transação do banco real.
	for _, id := range plantIDs {
		if p, ok := f.plants.byID[id]; !ok || p.UserID != userID {
			return nil, ErrInvalidPlant
		}
	}
	for _, id := range plantIDs {
		if !f.plants.byID[id].Active {
			return nil, ErrArchivedPlant
		}
	}

	created := make([]domain.Watering, 0, len(plantIDs))
	for _, id := range plantIDs {
		w := domain.Watering{ID: uuid.New(), PlantID: id, PerformedAt: performedAt, CreatedAt: fixedNow, UpdatedAt: fixedNow}
		f.waterings[w.ID] = w
		created = append(created, f.hydrate(w))
	}
	return created, nil
}

func (f *fakeRepo) FindByID(_ context.Context, userID, id uuid.UUID) (domain.Watering, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	w, ok := f.owned(userID, id)
	if !ok {
		return domain.Watering{}, ErrWateringNotFound
	}
	return f.hydrate(w), nil
}

func (f *fakeRepo) List(_ context.Context, userID uuid.UUID, filter Filter, limit, offset int) ([]domain.Watering, int, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	var matched []domain.Watering
	for _, w := range f.waterings {
		p := f.plants.byID[w.PlantID]
		switch {
		case p.UserID != userID:
		case filter.PlantID != nil && w.PlantID != *filter.PlantID:
		case filter.PerformedFrom != nil && w.PerformedAt.Before(*filter.PerformedFrom):
		case filter.PerformedTo != nil && w.PerformedAt.After(*filter.PerformedTo):
		case filter.PlantActive != nil && p.Active != *filter.PlantActive:
		default:
			matched = append(matched, f.hydrate(w))
		}
	}

	slices.SortFunc(matched, func(a, b domain.Watering) int { return b.PerformedAt.Compare(a.PerformedAt) })

	total := len(matched)
	return matched[min(offset, total):min(offset+limit, total)], total, nil
}

func (f *fakeRepo) Update(_ context.Context, userID uuid.UUID, w domain.Watering) (domain.Watering, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	existing, ok := f.owned(userID, w.ID)
	if !ok {
		return domain.Watering{}, ErrWateringNotFound
	}
	existing.PerformedAt = w.PerformedAt
	existing.UpdatedAt = fixedNow
	f.waterings[w.ID] = existing
	return existing, nil
}

func (f *fakeRepo) Delete(_ context.Context, userID, id uuid.UUID) error {
	f.mu.Lock()
	defer f.mu.Unlock()

	if _, ok := f.owned(userID, id); !ok {
		return ErrWateringNotFound
	}
	delete(f.waterings, id)
	return nil
}

func (f *fakeRepo) ListPlantStatus(_ context.Context, userID uuid.UUID) ([]PlantWateringView, error) {
	f.mu.Lock()
	defer f.mu.Unlock()

	views := make([]PlantWateringView, 0)
	for _, p := range f.plants.byID {
		if p.UserID != userID || !p.Active {
			continue
		}
		v := PlantWateringView{PlantID: p.ID, PlantName: plant.DisplayName(p)}
		for _, w := range f.waterings {
			if w.PlantID == p.ID && (v.LastWateredAt == nil || w.PerformedAt.After(*v.LastWateredAt)) {
				last := w.PerformedAt
				v.LastWateredAt = &last
			}
		}
		views = append(views, v)
	}

	// Nunca regadas primeiro, depois da rega mais antiga para a mais recente.
	slices.SortFunc(views, func(a, b PlantWateringView) int {
		switch {
		case a.LastWateredAt == nil && b.LastWateredAt == nil:
			return strings.Compare(a.PlantName, b.PlantName)
		case a.LastWateredAt == nil:
			return -1
		case b.LastWateredAt == nil:
			return 1
		}
		return cmp.Or(a.LastWateredAt.Compare(*b.LastWateredAt), strings.Compare(a.PlantName, b.PlantName))
	})

	return views, nil
}

// testEnv reúne o service e os dados de apoio usados pelos testes.
type testEnv struct {
	svc    Service
	plants *fakePlants
}

func newTestEnv(t *testing.T) *testEnv {
	t.Helper()

	plants := &fakePlants{byID: make(map[uuid.UUID]domain.Plant)}
	repo := &fakeRepo{waterings: make(map[uuid.UUID]domain.Watering), plants: plants}

	v, err := validator.New()
	if err != nil {
		t.Fatalf("validator.New retornou erro: %v", err)
	}

	svc := NewService(repo, plants, v).(*service)
	svc.now = func() time.Time { return fixedNow }

	return &testEnv{svc: svc, plants: plants}
}

func (e *testEnv) addPlant(userID uuid.UUID, nickname string) uuid.UUID {
	id := uuid.New()
	e.plants.byID[id] = domain.Plant{ID: id, UserID: userID, Nickname: &nickname, Active: true}
	return id
}

func (e *testEnv) archivePlant(id uuid.UUID) {
	p := e.plants.byID[id]
	p.Active = false
	e.plants.byID[id] = p
}

func ptr[T any](v T) *T {
	return &v
}

// at retorna um LocalDateTime deslocado de fixedNow.
func at(offset time.Duration) *datetime.LocalDateTime {
	d := datetime.New(fixedNow.Add(offset))
	return &d
}

func assertValidationError(t *testing.T, err error) {
	t.Helper()

	var validationErrs validatorpkg.ValidationErrors
	if !errors.As(err, &validationErrs) {
		t.Fatalf("esperava erro de validação, obteve: %v", err)
	}
}

func create(t *testing.T, svc Service, userID, plantID uuid.UUID, performedAt *datetime.LocalDateTime) WateringResponse {
	t.Helper()

	w, err := svc.Create(context.Background(), userID, CreateInput{PlantID: &plantID, PerformedAt: performedAt})
	if err != nil {
		t.Fatalf("Create retornou erro: %v", err)
	}
	return w
}

func TestCreate(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	w := create(t, env.svc, userID, plantID, at(-time.Hour))

	if w.ID == uuid.Nil {
		t.Error("esperava id gerado")
	}
	if w.Plant.ID != plantID || w.Plant.DisplayName != "Samambaia" {
		t.Errorf("esperava a planta no resumo, obteve %+v", w.Plant)
	}
	if !w.PerformedAt.Equal(fixedNow.Add(-time.Hour)) {
		t.Errorf("esperava performed_at uma hora antes de agora, obteve %v", w.PerformedAt)
	}
}

func TestCreateAcceptsNow(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	create(t, env.svc, userID, plantID, at(0))
}

func TestCreateValidation(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	tests := map[string]CreateInput{
		"sem planta": {PerformedAt: at(0)},
		"sem data":   {PlantID: &plantID},
	}

	for name, input := range tests {
		t.Run(name, func(t *testing.T) {
			_, err := env.svc.Create(context.Background(), userID, input)
			assertValidationError(t, err)
		})
	}
}

func TestCreateInFuture(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	_, err := env.svc.Create(context.Background(), userID, CreateInput{PlantID: &plantID, PerformedAt: at(time.Minute)})
	if !errors.Is(err, ErrPerformedAtInFuture) {
		t.Errorf("esperava ErrPerformedAtInFuture, obteve: %v", err)
	}
}

func TestCreateWithInvalidPlant(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner, other := uuid.New(), uuid.New()
	othersPlant := env.addPlant(other, "Alecrim")
	missing := uuid.New()

	for name, plantID := range map[string]uuid.UUID{"planta de outro usuário": othersPlant, "planta inexistente": missing} {
		t.Run(name, func(t *testing.T) {
			_, err := env.svc.Create(ctx, owner, CreateInput{PlantID: &plantID, PerformedAt: at(0)})
			if !errors.Is(err, ErrInvalidPlant) {
				t.Errorf("esperava ErrInvalidPlant, obteve: %v", err)
			}
		})
	}
}

func TestCreateWithArchivedPlant(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")
	env.archivePlant(plantID)

	if _, err := env.svc.Create(ctx, userID, CreateInput{PlantID: &plantID, PerformedAt: at(0)}); !errors.Is(err, ErrArchivedPlant) {
		t.Errorf("esperava ErrArchivedPlant, obteve: %v", err)
	}
}

func TestCreateBatch(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	userID := uuid.New()
	samambaia := env.addPlant(userID, "Samambaia")
	alecrim := env.addPlant(userID, "Alecrim")

	batch, err := env.svc.CreateBatch(ctx, userID, CreateBatchInput{PlantIDs: []uuid.UUID{samambaia, alecrim}, PerformedAt: at(-time.Hour)})
	if err != nil {
		t.Fatalf("CreateBatch retornou erro: %v", err)
	}

	if len(batch.Data) != 2 {
		t.Fatalf("esperava 2 regas, obteve %+v", batch.Data)
	}
	for i, want := range []struct {
		id   uuid.UUID
		name string
	}{{samambaia, "Samambaia"}, {alecrim, "Alecrim"}} {
		got := batch.Data[i]
		if got.ID == uuid.Nil || got.Plant.ID != want.id || got.Plant.DisplayName != want.name {
			t.Errorf("rega %d: esperava a planta %s na ordem enviada, obteve %+v", i, want.name, got)
		}
		if !got.PerformedAt.Equal(fixedNow.Add(-time.Hour)) {
			t.Errorf("rega %d: esperava performed_at uma hora antes de agora, obteve %v", i, got.PerformedAt)
		}
	}

	list, err := env.svc.List(ctx, userID, ListInput{})
	if err != nil || list.Total != 2 {
		t.Errorf("esperava as 2 regas gravadas, obteve total=%d err=%v", list.Total, err)
	}
}

func TestCreateBatchValidation(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	tooMany := make([]uuid.UUID, MaxBatchSize+1)
	for i := range tooMany {
		tooMany[i] = uuid.New()
	}

	tests := map[string]CreateBatchInput{
		"sem plantas":     {PerformedAt: at(0)},
		"lista vazia":     {PlantIDs: []uuid.UUID{}, PerformedAt: at(0)},
		"planta repetida": {PlantIDs: []uuid.UUID{plantID, plantID}, PerformedAt: at(0)},
		"acima do limite": {PlantIDs: tooMany, PerformedAt: at(0)},
		"sem data":        {PlantIDs: []uuid.UUID{plantID}},
	}

	for name, input := range tests {
		t.Run(name, func(t *testing.T) {
			_, err := env.svc.CreateBatch(context.Background(), userID, input)
			assertValidationError(t, err)
		})
	}
}

func TestCreateBatchInFuture(t *testing.T) {
	env := newTestEnv(t)
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")

	_, err := env.svc.CreateBatch(context.Background(), userID, CreateBatchInput{PlantIDs: []uuid.UUID{plantID}, PerformedAt: at(time.Minute)})
	if !errors.Is(err, ErrPerformedAtInFuture) {
		t.Errorf("esperava ErrPerformedAtInFuture, obteve: %v", err)
	}
}

func TestCreateBatchIsAllOrNothing(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner, other := uuid.New(), uuid.New()
	valid := env.addPlant(owner, "Samambaia")
	othersPlant := env.addPlant(other, "Alecrim")
	archived := env.addPlant(owner, "Hortelã")
	env.archivePlant(archived)

	tests := []struct {
		name    string
		plantID uuid.UUID
		want    error
	}{
		{name: "planta de outro usuário", plantID: othersPlant, want: ErrInvalidPlant},
		{name: "planta inexistente", plantID: uuid.New(), want: ErrInvalidPlant},
		{name: "planta arquivada", plantID: archived, want: ErrArchivedPlant},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			_, err := env.svc.CreateBatch(ctx, owner, CreateBatchInput{PlantIDs: []uuid.UUID{valid, tt.plantID}, PerformedAt: at(0)})
			if !errors.Is(err, tt.want) {
				t.Errorf("esperava %v, obteve: %v", tt.want, err)
			}

			// A planta válida também fica sem rega.
			list, err := env.svc.List(ctx, owner, ListInput{})
			if err != nil || list.Total != 0 {
				t.Errorf("esperava nenhuma rega gravada, obteve total=%d err=%v", list.Total, err)
			}
		})
	}
}

func TestArchivedPlantWateringsAreReadOnly(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")
	existing := create(t, env.svc, userID, plantID, at(-time.Hour))
	env.archivePlant(plantID)

	if _, err := env.svc.Update(ctx, userID, existing.ID, UpdateInput{PerformedAt: at(-2 * time.Hour)}); !errors.Is(err, ErrArchivedPlantReadOnly) {
		t.Errorf("Update: esperava ErrArchivedPlantReadOnly, obteve: %v", err)
	}
	if err := env.svc.Delete(ctx, userID, existing.ID); !errors.Is(err, ErrArchivedPlantReadOnly) {
		t.Errorf("Delete: esperava ErrArchivedPlantReadOnly, obteve: %v", err)
	}

	// A rega continua intacta e legível.
	got, err := env.svc.Get(ctx, userID, existing.ID)
	if err != nil || !got.PerformedAt.Equal(fixedNow.Add(-time.Hour)) {
		t.Errorf("esperava a rega intacta, obteve %+v err=%v", got, err)
	}
	list, err := env.svc.ListPlant(ctx, userID, plantID, ListInput{})
	if err != nil || list.Total != 1 {
		t.Errorf("esperava listar a rega da planta arquivada, obteve total=%d err=%v", list.Total, err)
	}
	status, err := env.svc.ListStatus(ctx, userID)
	if err != nil || len(status.Data) != 0 {
		t.Errorf("esperava a planta arquivada fora da situação de rega, obteve %+v err=%v", status.Data, err)
	}
}

func TestUpdate(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")
	w := create(t, env.svc, userID, plantID, at(-time.Hour))

	updated, err := env.svc.Update(ctx, userID, w.ID, UpdateInput{PerformedAt: at(-3 * time.Hour)})
	if err != nil {
		t.Fatalf("Update retornou erro: %v", err)
	}
	if !updated.PerformedAt.Equal(fixedNow.Add(-3*time.Hour)) || updated.Plant.DisplayName != "Samambaia" {
		t.Errorf("esperava a nova data e a planta mantida, obteve %+v", updated)
	}

	_, err = env.svc.Update(ctx, userID, w.ID, UpdateInput{})
	assertValidationError(t, err)

	if _, err := env.svc.Update(ctx, userID, w.ID, UpdateInput{PerformedAt: at(time.Hour)}); !errors.Is(err, ErrPerformedAtInFuture) {
		t.Errorf("esperava ErrPerformedAtInFuture, obteve: %v", err)
	}

	if _, err := env.svc.Update(ctx, userID, uuid.New(), UpdateInput{PerformedAt: at(0)}); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("rega inexistente: esperava ErrWateringNotFound, obteve: %v", err)
	}
}

func TestDelete(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	userID := uuid.New()
	plantID := env.addPlant(userID, "Samambaia")
	w := create(t, env.svc, userID, plantID, at(-time.Hour))

	if err := env.svc.Delete(ctx, userID, w.ID); err != nil {
		t.Fatalf("Delete retornou erro: %v", err)
	}
	if _, err := env.svc.Get(ctx, userID, w.ID); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("esperava ErrWateringNotFound depois de excluir, obteve: %v", err)
	}
	if err := env.svc.Delete(ctx, userID, w.ID); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("esperava ErrWateringNotFound ao excluir de novo, obteve: %v", err)
	}
}

func TestOtherUserCannotAccess(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner, intruder := uuid.New(), uuid.New()
	plantID := env.addPlant(owner, "Samambaia")
	w := create(t, env.svc, owner, plantID, at(-time.Hour))

	if _, err := env.svc.Get(ctx, intruder, w.ID); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("Get: esperava ErrWateringNotFound, obteve: %v", err)
	}
	if _, err := env.svc.Update(ctx, intruder, w.ID, UpdateInput{PerformedAt: at(0)}); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("Update: esperava ErrWateringNotFound, obteve: %v", err)
	}
	if err := env.svc.Delete(ctx, intruder, w.ID); !errors.Is(err, ErrWateringNotFound) {
		t.Errorf("Delete: esperava ErrWateringNotFound, obteve: %v", err)
	}

	list, err := env.svc.List(ctx, intruder, ListInput{})
	if err != nil || list.Total != 0 {
		t.Errorf("esperava listagem vazia para outro usuário, obteve total=%d err=%v", list.Total, err)
	}
	status, err := env.svc.ListStatus(ctx, intruder)
	if err != nil || len(status.Data) != 0 {
		t.Errorf("esperava situação vazia para outro usuário, obteve %+v err=%v", status.Data, err)
	}

	// A rega continua intacta para o dono.
	if got, err := env.svc.Get(ctx, owner, w.ID); err != nil || !got.PerformedAt.Equal(fixedNow.Add(-time.Hour)) {
		t.Errorf("esperava a rega intacta para o dono, obteve %+v err=%v", got, err)
	}
}

func TestListFiltersAndPagination(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner, other := uuid.New(), uuid.New()
	samambaia := env.addPlant(owner, "Samambaia")
	alecrim := env.addPlant(owner, "Alecrim")
	othersPlant := env.addPlant(other, "Hortelã")

	oldest := create(t, env.svc, owner, samambaia, at(-72*time.Hour))
	middle := create(t, env.svc, owner, alecrim, at(-48*time.Hour))
	newest := create(t, env.svc, owner, samambaia, at(-24*time.Hour))
	create(t, env.svc, other, othersPlant, at(-time.Hour))
	env.archivePlant(alecrim)

	all, err := env.svc.List(ctx, owner, ListInput{})
	if err != nil {
		t.Fatalf("List retornou erro: %v", err)
	}
	if all.Total != 3 || all.Page != 1 || all.PageSize != pagination.DefaultPageSize {
		t.Fatalf("esperava 3 regas na página padrão, obteve %+v", all)
	}
	if all.Data[0].ID != newest.ID || all.Data[1].ID != middle.ID || all.Data[2].ID != oldest.ID {
		t.Errorf("esperava ordem da mais recente para a mais antiga, obteve %+v", all.Data)
	}

	tests := []struct {
		name  string
		input ListInput
		want  []uuid.UUID
	}{
		{name: "por planta", input: ListInput{PlantID: &samambaia}, want: []uuid.UUID{newest.ID, oldest.ID}},
		{name: "a partir de", input: ListInput{PerformedFrom: at(-48 * time.Hour)}, want: []uuid.UUID{newest.ID, middle.ID}},
		{name: "até", input: ListInput{PerformedTo: at(-48 * time.Hour)}, want: []uuid.UUID{middle.ID, oldest.ID}},
		{name: "plantas ativas", input: ListInput{PlantActive: ptr(true)}, want: []uuid.UUID{newest.ID, oldest.ID}},
		{name: "plantas arquivadas", input: ListInput{PlantActive: ptr(false)}, want: []uuid.UUID{middle.ID}},
		{name: "segunda página", input: ListInput{Params: pagination.Params{Page: 2, PageSize: 2}}, want: []uuid.UUID{oldest.ID}},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			list, err := env.svc.List(ctx, owner, tt.input)
			if err != nil {
				t.Fatalf("List retornou erro: %v", err)
			}
			got := make([]uuid.UUID, 0, len(list.Data))
			for _, w := range list.Data {
				got = append(got, w.ID)
			}
			if !slices.Equal(got, tt.want) {
				t.Errorf("esperava %v, obteve %v", tt.want, got)
			}
		})
	}

	page, err := env.svc.List(ctx, owner, ListInput{Params: pagination.Params{Page: 2, PageSize: 2}})
	if err != nil || page.Total != 3 || page.Page != 2 || page.PageSize != 2 {
		t.Errorf("esperava total 3 na página 2 de tamanho 2, obteve %+v err=%v", page, err)
	}
}

func TestListPlant(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner, other := uuid.New(), uuid.New()
	samambaia := env.addPlant(owner, "Samambaia")
	alecrim := env.addPlant(owner, "Alecrim")

	create(t, env.svc, owner, samambaia, at(-2*time.Hour))
	create(t, env.svc, owner, samambaia, at(-time.Hour))
	create(t, env.svc, owner, alecrim, at(-time.Hour))

	list, err := env.svc.ListPlant(ctx, owner, samambaia, ListInput{})
	if err != nil {
		t.Fatalf("ListPlant retornou erro: %v", err)
	}
	if list.Total != 2 || list.Data[0].Plant.ID != samambaia || list.Data[1].Plant.ID != samambaia {
		t.Errorf("esperava 2 regas da Samambaia, obteve %+v", list.Data)
	}

	// Um plant_id vindo da query string não escapa da planta da rota.
	list, err = env.svc.ListPlant(ctx, owner, samambaia, ListInput{PlantID: &alecrim})
	if err != nil || list.Total != 2 {
		t.Errorf("esperava a planta da rota prevalecer, obteve total=%d err=%v", list.Total, err)
	}

	if _, err := env.svc.ListPlant(ctx, other, samambaia, ListInput{}); !errors.Is(err, plant.ErrPlantNotFound) {
		t.Errorf("planta de outro usuário: esperava plant.ErrPlantNotFound, obteve: %v", err)
	}
	if _, err := env.svc.ListPlant(ctx, owner, uuid.New(), ListInput{}); !errors.Is(err, plant.ErrPlantNotFound) {
		t.Errorf("planta inexistente: esperava plant.ErrPlantNotFound, obteve: %v", err)
	}
}

func TestListStatus(t *testing.T) {
	env := newTestEnv(t)
	ctx := context.Background()
	owner := uuid.New()
	samambaia := env.addPlant(owner, "Samambaia")
	alecrim := env.addPlant(owner, "Alecrim")
	hortela := env.addPlant(owner, "Hortelã")
	arquivada := env.addPlant(owner, "Arquivada")

	// Samambaia: última rega há 1 hora (a mais recente).
	create(t, env.svc, owner, samambaia, at(-48*time.Hour))
	create(t, env.svc, owner, samambaia, at(-time.Hour))
	// Alecrim: última rega há 24 horas. Hortelã nunca foi regada.
	create(t, env.svc, owner, alecrim, at(-24*time.Hour))
	create(t, env.svc, owner, arquivada, at(-96*time.Hour))
	env.archivePlant(arquivada)

	status, err := env.svc.ListStatus(ctx, owner)
	if err != nil {
		t.Fatalf("ListStatus retornou erro: %v", err)
	}

	if len(status.Data) != 3 {
		t.Fatalf("esperava 3 plantas ativas, obteve %+v", status.Data)
	}

	hortelaStatus, alecrimStatus, samambaiaStatus := status.Data[0], status.Data[1], status.Data[2]
	if hortelaStatus.Plant.ID != hortela || hortelaStatus.LastWateredAt != nil {
		t.Errorf("esperava a Hortelã, nunca regada, primeiro; obteve %+v", hortelaStatus)
	}
	if alecrimStatus.Plant.ID != alecrim || alecrimStatus.LastWateredAt == nil || !alecrimStatus.LastWateredAt.Equal(fixedNow.Add(-24*time.Hour)) {
		t.Errorf("esperava o Alecrim em segundo, com a rega de 24 horas atrás; obteve %+v", alecrimStatus)
	}
	if samambaiaStatus.Plant.ID != samambaia || samambaiaStatus.Plant.DisplayName != "Samambaia" ||
		samambaiaStatus.LastWateredAt == nil || !samambaiaStatus.LastWateredAt.Equal(fixedNow.Add(-time.Hour)) {
		t.Errorf("esperava a Samambaia por último, com a rega mais recente; obteve %+v", samambaiaStatus)
	}
}
