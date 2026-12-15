package watering

import (
	"errors"
	"net/http"

	"github.com/go-playground/validator/v10"
	"github.com/google/uuid"

	"github.com/matheusantiquera/garden-manager/backend/internal/auth"
	"github.com/matheusantiquera/garden-manager/backend/internal/plant"
	"github.com/matheusantiquera/garden-manager/backend/pkg/datetime"
	"github.com/matheusantiquera/garden-manager/backend/pkg/httpx"
	"github.com/matheusantiquera/garden-manager/backend/pkg/pagination"
	"github.com/matheusantiquera/garden-manager/backend/pkg/token"
)

// Handler expõe as rotas HTTP de regas.
type Handler struct {
	service Service
}

// NewHandler cria um Handler de regas.
func NewHandler(service Service) *Handler {
	return &Handler{service: service}
}

// RegisterRoutes registra as rotas de regas no mux informado, incluindo a
// listagem aninhada em /plants/{id} e a situação de rega das plantas. Todas
// exigem autenticação via access token.
func (h *Handler) RegisterRoutes(mux *http.ServeMux, tokens token.Manager) {
	requireAuth := auth.RequireAuth(tokens)

	mux.Handle("POST /api/v1/waterings", requireAuth(http.HandlerFunc(h.create)))
	mux.Handle("POST /api/v1/waterings/batch", requireAuth(http.HandlerFunc(h.createBatch)))
	mux.Handle("GET /api/v1/waterings", requireAuth(http.HandlerFunc(h.list)))
	mux.Handle("GET /api/v1/waterings/{id}", requireAuth(http.HandlerFunc(h.get)))
	mux.Handle("PUT /api/v1/waterings/{id}", requireAuth(http.HandlerFunc(h.update)))
	mux.Handle("DELETE /api/v1/waterings/{id}", requireAuth(http.HandlerFunc(h.delete)))

	mux.Handle("GET /api/v1/plants/{id}/waterings", requireAuth(http.HandlerFunc(h.listPlant)))
	mux.Handle("GET /api/v1/watering-status", requireAuth(http.HandlerFunc(h.listStatus)))
}

func (h *Handler) create(w http.ResponseWriter, r *http.Request) {
	userID, ok := authenticatedUser(w, r)
	if !ok {
		return
	}

	var input CreateInput
	if !decodeBody(w, r, &input) {
		return
	}

	watering, err := h.service.Create(r.Context(), userID, input)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusCreated, watering)
}

func (h *Handler) createBatch(w http.ResponseWriter, r *http.Request) {
	userID, ok := authenticatedUser(w, r)
	if !ok {
		return
	}

	var input CreateBatchInput
	if !decodeBody(w, r, &input) {
		return
	}

	waterings, err := h.service.CreateBatch(r.Context(), userID, input)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusCreated, waterings)
}

func (h *Handler) list(w http.ResponseWriter, r *http.Request) {
	userID, ok := authenticatedUser(w, r)
	if !ok {
		return
	}

	input, err := parseListInput(r)
	if err != nil {
		httpx.WriteError(w, http.StatusBadRequest, err.Error(), nil)
		return
	}

	waterings, err := h.service.List(r.Context(), userID, input)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusOK, waterings)
}

func (h *Handler) listPlant(w http.ResponseWriter, r *http.Request) {
	userID, plantID, ok := userAndPathID(w, r, "id de planta inválido")
	if !ok {
		return
	}

	input, err := parseListInput(r)
	if err != nil {
		httpx.WriteError(w, http.StatusBadRequest, err.Error(), nil)
		return
	}

	waterings, err := h.service.ListPlant(r.Context(), userID, plantID, input)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusOK, waterings)
}

func (h *Handler) get(w http.ResponseWriter, r *http.Request) {
	userID, id, ok := userAndPathID(w, r, "id de rega inválido")
	if !ok {
		return
	}

	watering, err := h.service.Get(r.Context(), userID, id)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusOK, watering)
}

func (h *Handler) update(w http.ResponseWriter, r *http.Request) {
	userID, id, ok := userAndPathID(w, r, "id de rega inválido")
	if !ok {
		return
	}

	var input UpdateInput
	if !decodeBody(w, r, &input) {
		return
	}

	watering, err := h.service.Update(r.Context(), userID, id, input)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusOK, watering)
}

func (h *Handler) delete(w http.ResponseWriter, r *http.Request) {
	userID, id, ok := userAndPathID(w, r, "id de rega inválido")
	if !ok {
		return
	}

	if err := h.service.Delete(r.Context(), userID, id); err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusNoContent, nil)
}

func (h *Handler) listStatus(w http.ResponseWriter, r *http.Request) {
	userID, ok := authenticatedUser(w, r)
	if !ok {
		return
	}

	status, err := h.service.ListStatus(r.Context(), userID)
	if err != nil {
		writeServiceError(w, r, err)
		return
	}

	httpx.JSON(w, http.StatusOK, status)
}

// authenticatedUser extrai o usuário autenticado. Em caso de falha, já
// escreve a resposta de erro e retorna ok=false.
func authenticatedUser(w http.ResponseWriter, r *http.Request) (uuid.UUID, bool) {
	userID, ok := auth.UserIDFromContext(r.Context())
	if !ok {
		httpx.WriteError(w, http.StatusUnauthorized, "não autenticado", nil)
	}
	return userID, ok
}

// userAndPathID extrai o usuário autenticado e o {id} da rota, usando
// invalidIDMessage quando o id não é um UUID. Em caso de falha, já escreve a
// resposta de erro e retorna ok=false.
func userAndPathID(w http.ResponseWriter, r *http.Request, invalidIDMessage string) (userID, id uuid.UUID, ok bool) {
	userID, ok = authenticatedUser(w, r)
	if !ok {
		return uuid.Nil, uuid.Nil, false
	}

	id, err := uuid.Parse(r.PathValue("id"))
	if err != nil {
		httpx.WriteError(w, http.StatusBadRequest, invalidIDMessage, nil)
		return uuid.Nil, uuid.Nil, false
	}

	return userID, id, true
}

// decodeBody lê o corpo JSON em v. Em caso de falha, já escreve a resposta de
// erro (com mensagem específica para datas fora do formato) e retorna false.
func decodeBody(w http.ResponseWriter, r *http.Request, v any) bool {
	err := httpx.DecodeJSON(r, v)
	switch {
	case err == nil:
		return true
	case errors.Is(err, datetime.ErrInvalidFormat):
		httpx.WriteError(w, http.StatusBadRequest, datetime.ErrInvalidFormat.Error(), nil)
	default:
		httpx.WriteError(w, http.StatusBadRequest, "corpo da requisição inválido", nil)
	}
	return false
}

// parseListInput lê page, page_size, plant_id, plant_active, performed_from e
// performed_to da query string.
func parseListInput(r *http.Request) (ListInput, error) {
	params, err := pagination.Parse(r)
	if err != nil {
		return ListInput{}, err
	}
	input := ListInput{Params: params}
	query := r.URL.Query()

	if input.PlantID, err = parseUUIDParam(query.Get("plant_id"), "plant_id"); err != nil {
		return ListInput{}, err
	}
	if input.PlantActive, err = parseBoolParam(query.Get("plant_active"), "plant_active"); err != nil {
		return ListInput{}, err
	}
	if input.PerformedFrom, err = parseDateTimeParam(query.Get("performed_from"), "performed_from"); err != nil {
		return ListInput{}, err
	}
	if input.PerformedTo, err = parseDateTimeParam(query.Get("performed_to"), "performed_to"); err != nil {
		return ListInput{}, err
	}

	return input, nil
}

// parseUUIDParam converte um parâmetro opcional da query string em UUID.
func parseUUIDParam(raw, name string) (*uuid.UUID, error) {
	if raw == "" {
		return nil, nil
	}
	id, err := uuid.Parse(raw)
	if err != nil {
		return nil, errors.New("parâmetro " + name + " inválido")
	}
	return &id, nil
}

// parseBoolParam converte um parâmetro opcional da query string em bool (true ou false).
func parseBoolParam(raw, name string) (*bool, error) {
	switch raw {
	case "":
		return nil, nil
	case "true":
		v := true
		return &v, nil
	case "false":
		v := false
		return &v, nil
	}
	return nil, errors.New("parâmetro " + name + " inválido (true ou false)")
}

// parseDateTimeParam converte um parâmetro opcional da query string no
// formato AAAA-MM-DD HH:mm:ss.
func parseDateTimeParam(raw, name string) (*datetime.LocalDateTime, error) {
	if raw == "" {
		return nil, nil
	}
	d, err := datetime.Parse(raw)
	if err != nil {
		return nil, errors.New("parâmetro " + name + " inválido (use o formato AAAA-MM-DD HH:mm:ss)")
	}
	return &d, nil
}

// writeServiceError traduz um erro do service para uma resposta HTTP. Erros
// inesperados viram 500 e ficam registrados no log.
func writeServiceError(w http.ResponseWriter, r *http.Request, err error) {
	var validationErrs validator.ValidationErrors
	if errors.As(err, &validationErrs) {
		httpx.WriteError(w, http.StatusBadRequest, "dados inválidos", httpx.ValidationDetails(validationErrs))
		return
	}

	switch {
	case errors.Is(err, ErrWateringNotFound), errors.Is(err, plant.ErrPlantNotFound):
		httpx.WriteError(w, http.StatusNotFound, err.Error(), nil)
	case errors.Is(err, ErrInvalidPlant), errors.Is(err, ErrArchivedPlant), errors.Is(err, ErrArchivedPlantReadOnly),
		errors.Is(err, ErrPerformedAtInFuture):
		httpx.WriteError(w, http.StatusUnprocessableEntity, err.Error(), nil)
	default:
		httpx.WriteInternalError(w, r, err)
	}
}
