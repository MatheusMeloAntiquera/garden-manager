// Command api sobe o servidor HTTP da API do garden-manager.
package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/matheusantiquera/garden-manager/backend/config"
	"github.com/matheusantiquera/garden-manager/backend/internal/app"
	"github.com/matheusantiquera/garden-manager/backend/pkg/logger"
)

func main() {
	log := logger.New()
	// Logger usado pelo httpx.WriteInternalError ao registrar erros 500.
	slog.SetDefault(log)

	if err := run(log); err != nil {
		log.Error("encerrando com erro", "error", err)
		os.Exit(1)
	}
}

func run(log *slog.Logger) error {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	cfg, err := config.New()
	if err != nil {
		return err
	}

	api, err := app.New(ctx, cfg)
	if err != nil {
		return err
	}
	defer api.Close()

	server := &http.Server{
		Addr:              ":" + cfg.HTTPPort,
		Handler:           api.Handler,
		ReadHeaderTimeout: 5 * time.Second,
	}

	serverErr := make(chan error, 1)
	go func() {
		log.Info("servidor iniciado", "port", cfg.HTTPPort)
		if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			serverErr <- err
			return
		}
		serverErr <- nil
	}()

	select {
	case <-ctx.Done():
		log.Info("encerrando servidor")
	case err := <-serverErr:
		if err != nil {
			return err
		}
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	return server.Shutdown(shutdownCtx)
}
