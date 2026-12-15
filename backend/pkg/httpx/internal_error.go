package httpx

import (
	"log/slog"
	"net/http"
)

// WriteInternalError registra err no log e responde 500 com a mensagem
// genérica "erro interno": o detalhe do erro fica só no log, nunca na
// resposta. O log sai pelo logger padrão do slog (configurado em cmd/api e
// cmd/lambda) com o método, a rota (o padrão registrado no ServeMux, sem os
// IDs) e o erro.
func WriteInternalError(w http.ResponseWriter, r *http.Request, err error) {
	route := r.Pattern
	if route == "" {
		route = r.Method + " " + r.URL.Path
	}
	slog.ErrorContext(r.Context(), "erro interno",
		"method", r.Method,
		"route", route,
		"error", err,
	)
	WriteError(w, http.StatusInternalServerError, "erro interno", nil)
}
