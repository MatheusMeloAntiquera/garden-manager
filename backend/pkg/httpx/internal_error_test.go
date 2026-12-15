package httpx

import (
	"bytes"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestWriteInternalErrorLogsAndHidesTheError(t *testing.T) {
	var logs bytes.Buffer
	previous := slog.Default()
	slog.SetDefault(slog.New(slog.NewJSONHandler(&logs, nil)))
	defer slog.SetDefault(previous)

	mux := http.NewServeMux()
	mux.HandleFunc("GET /environments/{id}", func(w http.ResponseWriter, r *http.Request) {
		WriteInternalError(w, r, errors.New(`column s.plant_id does not exist`))
	})
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/environments/0199", nil))

	if rec.Code != http.StatusInternalServerError {
		t.Fatalf("status = %d, quer 500", rec.Code)
	}
	if body := rec.Body.String(); strings.Contains(body, "plant_id") || !strings.Contains(body, "erro interno") {
		t.Errorf("resposta não deveria expor o erro: %s", body)
	}

	var entry map[string]any
	if err := json.Unmarshal(logs.Bytes(), &entry); err != nil {
		t.Fatalf("log não é JSON: %v (%s)", err, logs.String())
	}
	want := map[string]any{
		"level":  "ERROR",
		"msg":    "erro interno",
		"method": "GET",
		"route":  "GET /environments/{id}",
		"error":  "column s.plant_id does not exist",
	}
	for key, value := range want {
		if entry[key] != value {
			t.Errorf("log[%q] = %v, quer %v", key, entry[key], value)
		}
	}
}

func TestWriteInternalErrorWithoutPatternUsesThePath(t *testing.T) {
	var logs bytes.Buffer
	previous := slog.Default()
	slog.SetDefault(slog.New(slog.NewJSONHandler(&logs, nil)))
	defer slog.SetDefault(previous)

	WriteInternalError(httptest.NewRecorder(), httptest.NewRequest(http.MethodPost, "/x", nil), errors.New("falhou"))

	if !strings.Contains(logs.String(), `"route":"POST /x"`) {
		t.Errorf("rota sem padrão deveria usar o caminho: %s", logs.String())
	}
}
