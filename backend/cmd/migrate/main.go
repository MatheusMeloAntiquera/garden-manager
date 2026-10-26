// Command migrate aplica as migrations de backend/migrations no banco de
// DATABASE_URL. É usado pelo workflow de deploy contra o Neon: roda direto no
// runner (sem Docker) e usa o mesmo pgx da API.
//
// Uso: go run ./cmd/migrate [up|down|version]   (padrão: up; down desfaz 1)
package main

import (
	"errors"
	"fmt"
	"os"
	"regexp"

	"github.com/golang-migrate/migrate/v4"
	_ "github.com/golang-migrate/migrate/v4/database/pgx/v5"
	_ "github.com/golang-migrate/migrate/v4/source/file"

	"github.com/matheusantiquera/garden-manager/backend/pkg/logger"
)

func main() {
	log := logger.New()

	if err := run(); err != nil {
		log.Error("encerrando com erro", "error", err)
		os.Exit(1)
	}
}

func run() error {
	databaseURL := os.Getenv("DATABASE_URL")
	if databaseURL == "" {
		return errors.New("DATABASE_URL não definida")
	}

	command := "up"
	if len(os.Args) > 1 {
		command = os.Args[1]
	}

	// O driver pgx5 do migrate só reconhece o scheme pgx5://.
	databaseURL = regexp.MustCompile(`^postgres(ql)?://`).ReplaceAllString(databaseURL, "pgx5://")

	m, err := migrate.New("file://migrations", databaseURL)
	if err != nil {
		return fmt.Errorf("abrindo migrations: %w", err)
	}
	defer m.Close()

	switch command {
	case "up":
		err = m.Up()
	case "down":
		err = m.Steps(-1)
	case "version":
		version, dirty, verr := m.Version()
		if verr != nil && !errors.Is(verr, migrate.ErrNilVersion) {
			return verr
		}
		fmt.Printf("versão %d (dirty: %t)\n", version, dirty)
		return nil
	default:
		return fmt.Errorf("comando desconhecido %q (use up, down ou version)", command)
	}

	if err != nil && !errors.Is(err, migrate.ErrNoChange) {
		return err
	}
	return nil
}
