// Command lambda roda a API do garden-manager no AWS Lambda, atrás de um
// API Gateway HTTP API (payload 2.0). As rotas são as mesmas do cmd/api.
package main

import (
	"context"
	"log/slog"
	"net/url"
	"os"
	"strconv"

	"github.com/aws/aws-lambda-go/lambda"
	"github.com/awslabs/aws-lambda-go-api-proxy/httpadapter"

	// O runtime provided.al2023 não garante o zoneinfo; embute a base de
	// fusos para o time.LoadLocation de APP_TIMEZONE.
	_ "time/tzdata"

	"github.com/matheusantiquera/garden-manager/backend/config"
	"github.com/matheusantiquera/garden-manager/backend/internal/app"
	"github.com/matheusantiquera/garden-manager/backend/pkg/logger"
)

func main() {
	log := logger.New()
	// Logger usado pelo httpx.WriteInternalError ao registrar erros 500.
	slog.SetDefault(log)

	cfg, err := config.New()
	if err != nil {
		log.Error("encerrando com erro", "error", err)
		os.Exit(1)
	}

	// Cada instância atende uma requisição por vez; 2 conexões bastam e
	// mantêm o total de conexões no Neon baixo.
	cfg.DatabaseURL, err = withMaxConns(cfg.DatabaseURL, 2)
	if err != nil {
		log.Error("encerrando com erro", "error", err)
		os.Exit(1)
	}

	// Montado uma vez por instância do Lambda e reaproveitado entre
	// invocações. O pool não é fechado: a instância é descartada pela AWS.
	api, err := app.New(context.Background(), cfg)
	if err != nil {
		log.Error("encerrando com erro", "error", err)
		os.Exit(1)
	}

	lambda.Start(httpadapter.NewV2(api.Handler).ProxyWithContext)
}

// withMaxConns define pool_max_conns na connection string, que é lido pelo
// pgxpool. Fica fora do DATABASE_URL porque o migrate e o pg_dump usam a
// mesma string e não aceitam esse parâmetro.
func withMaxConns(databaseURL string, maxConns int) (string, error) {
	u, err := url.Parse(databaseURL)
	if err != nil {
		return "", err
	}
	q := u.Query()
	q.Set("pool_max_conns", strconv.Itoa(maxConns))
	u.RawQuery = q.Encode()
	return u.String(), nil
}
