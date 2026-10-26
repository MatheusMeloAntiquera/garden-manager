// Package app monta as dependências da API (banco, services e handlers) e
// devolve o http.Handler com todas as rotas. É compartilhado pelo servidor
// HTTP local (cmd/api) e pelo Lambda (cmd/lambda).
package app

import (
	"context"
	"fmt"
	"net/http"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/matheusantiquera/garden-manager/backend/config"
	"github.com/matheusantiquera/garden-manager/backend/internal/auth"
	"github.com/matheusantiquera/garden-manager/backend/internal/environment"
	"github.com/matheusantiquera/garden-manager/backend/internal/maintenance"
	"github.com/matheusantiquera/garden-manager/backend/internal/plant"
	"github.com/matheusantiquera/garden-manager/backend/internal/species"
	"github.com/matheusantiquera/garden-manager/backend/internal/watering"
	"github.com/matheusantiquera/garden-manager/backend/pkg/datetime"
	"github.com/matheusantiquera/garden-manager/backend/pkg/httpx"
	"github.com/matheusantiquera/garden-manager/backend/pkg/password"
	"github.com/matheusantiquera/garden-manager/backend/pkg/postgres"
	"github.com/matheusantiquera/garden-manager/backend/pkg/token"
	"github.com/matheusantiquera/garden-manager/backend/pkg/validator"
)

// App é a API montada: o handler com as rotas e o pool que precisa ser
// fechado no encerramento.
type App struct {
	Handler http.Handler
	pool    *pgxpool.Pool
}

// New configura o fuso, abre o pool de conexões e registra as rotas.
func New(ctx context.Context, cfg config.Config) (*App, error) {
	location, err := time.LoadLocation(cfg.Timezone)
	if err != nil {
		return nil, fmt.Errorf("carregando fuso APP_TIMEZONE: %w", err)
	}
	datetime.SetLocation(location)

	pool, err := postgres.New(ctx, cfg.DatabaseURL)
	if err != nil {
		return nil, err
	}

	handler, err := routes(pool, cfg)
	if err != nil {
		pool.Close()
		return nil, err
	}

	return &App{Handler: handler, pool: pool}, nil
}

// Close fecha o pool de conexões.
func (a *App) Close() {
	a.pool.Close()
}

func routes(pool *pgxpool.Pool, cfg config.Config) (http.Handler, error) {
	v, err := validator.New()
	if err != nil {
		return nil, err
	}

	hasher := password.NewHasher()
	tokens := token.NewManager(cfg.JWTSecret, cfg.AccessTokenTTL)

	authRepo := auth.NewRepository(pool)
	authService, err := auth.NewService(authRepo, hasher, tokens, v, cfg.RefreshTokenTTL)
	if err != nil {
		return nil, err
	}
	authHandler := auth.NewHandler(authService)

	environmentRepo := environment.NewRepository(pool)
	environmentService := environment.NewService(environmentRepo, v)
	environmentHandler := environment.NewHandler(environmentService)

	speciesRepo := species.NewRepository(pool)
	speciesService := species.NewService(speciesRepo)
	speciesHandler := species.NewHandler(speciesService)

	plantRepo := plant.NewRepository(pool)
	plantService := plant.NewService(plantRepo, environmentRepo, speciesRepo, v)
	plantHandler := plant.NewHandler(plantService)

	maintenanceService := maintenance.NewService(
		maintenance.NewTypeRepository(pool),
		maintenance.NewScheduleRepository(pool),
		maintenance.NewLogRepository(pool),
		plantRepo,
		v,
	)
	maintenanceHandler := maintenance.NewHandler(maintenanceService)

	wateringService := watering.NewService(watering.NewRepository(pool), plantRepo, v)
	wateringHandler := watering.NewHandler(wateringService)

	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", healthz(pool))
	authHandler.RegisterRoutes(mux, tokens)
	environmentHandler.RegisterRoutes(mux, tokens)
	speciesHandler.RegisterRoutes(mux, tokens)
	plantHandler.RegisterRoutes(mux, tokens)
	maintenanceHandler.RegisterRoutes(mux, tokens)
	wateringHandler.RegisterRoutes(mux, tokens)

	return mux, nil
}

// healthz responde 200 quando o banco responde ao ping e 503 caso contrário.
// É público e usado pelo smoke test do deploy.
func healthz(pool *pgxpool.Pool) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
		defer cancel()

		if err := pool.Ping(ctx); err != nil {
			httpx.WriteError(w, http.StatusServiceUnavailable, "banco de dados indisponível", nil)
			return
		}

		httpx.JSON(w, http.StatusOK, map[string]string{"status": "ok"})
	}
}
