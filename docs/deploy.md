# Deploy em produção

A API roda no **AWS Lambda**, atrás de um **API Gateway HTTP API** com domínio próprio. O banco é Postgres 18 no **Neon**, no plano free. O deploy e o backup diário rodam no **GitHub Actions**.

```
Android ──HTTPS──> api.<dominio>  (CNAME no Registro.br)
                      │
            API Gateway HTTP API (us-east-1), throttling de 10 req/s e burst de 20
                      │
            Lambda garden-manager-api (provided.al2023, arm64, 512 MB)
                      │
            Neon Postgres 18 (free, us-east-1, escala a zero)
```

| Arquivo | Papel |
|---|---|
| `deploy/bootstrap.yaml` | Recursos criados uma única vez, pelo console: OIDC do GitHub, roles, buckets e certificado |
| `deploy/template.yaml` | Stack `garden-manager` (SAM): Lambda, API, domínio e kill-switch. Publicada pelo workflow |
| `.github/workflows/backend-ci.yml` | Testes e build em PRs |
| `.github/workflows/backend-deploy.yml` | Testes, migrations, deploy e smoke test a cada push no `master` |
| `.github/workflows/db-backup.yml` | `pg_dump` diário para o S3 |

## Custos esperados

| Item | Custo por mês |
|---|---|
| Lambda (1M de requisições e 400 mil GB-s grátis por mês, sempre) | US$0 |
| API Gateway HTTP API (US$1 por milhão de requisições) | centavos |
| ACM, SNS e CloudWatch Logs (retenção de 14 dias) | US$0 |
| S3 (backups e artefatos, 30 dias) | menos de US$0,10 |
| Neon free (ao bater um limite, suspende até o mês seguinte em vez de cobrar) | US$0 |

O domínio custa cerca de R$40 por ano, pagos ao Registro.br.

A conta AWS nova fica no **Free plan**: até US$200 em créditos por 6 meses. Ao fim do prazo, a conta fecha se não migrar para o plano pago. Veja o [checklist de migração](#migração-para-o-plano-pago).

## 1. Conta AWS e avisos de custo

Faça tudo isto **antes de criar qualquer recurso**.

1. Crie a conta em <https://aws.amazon.com/free/> e escolha o **Free plan**.
2. Proteja o usuário root:
   - ative o MFA em *Security credentials*;
   - não crie access keys no root.
3. Crie um usuário administrador para o dia a dia:
   - no IAM, crie o usuário com a policy `AdministratorAccess` e MFA;
   - a partir daqui, use só esse usuário.
4. Em *Billing and Cost Management → Billing preferences*, ligue os **alertas do Free Tier** e os **alertas de billing do CloudWatch**.
5. Em *Billing and Cost Management → Budgets*, crie dois budgets:
   - **Zero spend budget**, pelo template, com o seu email;
   - **Budget mensal de custo**, chamado `garden-manager-monthly`:
     - valor de **US$5**;
     - em *Advanced options*, desmarque **Credits** para medir o custo líquido, que fica em US$0 enquanto os créditos cobrirem;
     - alertas por email em 50%, 80% e 100% do valor *Actual* e em 100% do valor *Forecasted*;
     - o tópico SNS do alerta de 100% *Actual* entra no [passo 6](#6-kill-switch-no-budget).
6. Em *Cost Anomaly Detection*, crie um monitor de **AWS services** com assinatura diária por email e limite de **US$1**.
7. Em *CloudWatch*, na região **us-east-1**, crie um alarme na métrica *Billing → EstimatedCharges* com valor maior que **5** e notificação por email.
8. Em *Billing → Cost allocation tags*, ative a tag `project`. Ela só aparece depois do primeiro deploy, porque todos os recursos levam `project=garden-manager`.

## 2. Domínio e banco

1. Compre o domínio no [Registro.br](https://registro.br) e use o DNS do próprio Registro.br. A API vai ficar em `api.<dominio>`.
2. Crie o banco no [Neon](https://neon.com), plano Free:
   - projeto `garden-manager`, **Postgres 18**, região **AWS us-east-1**;
   - em *Connect*, copie a connection string **sem pooling** (endpoint direto, com `sslmode=require`). A Lambda limita sozinha cada instância a 2 conexões.

## 3. Bootstrap (uma única vez)

1. No console do **CloudFormation**, em **us-east-1**, vá em *Create stack → With new resources* e envie o arquivo `deploy/bootstrap.yaml`.
   - Nome da stack: `garden-manager-bootstrap`.
   - Parâmetros: `ApiDomainName = api.<dominio>`. Os demais podem ficar no padrão.
   - Em *Tags*, adicione `project = garden-manager`.
   - Marque o aceite de criação de recursos IAM.
2. A stack fica em `CREATE_IN_PROGRESS`, aguardando a validação do certificado:
   - abra o certificado no **ACM**, que mostra um registro CNAME (nome e valor);
   - no Registro.br, em *DNS → Editar zona*, crie esse CNAME. O nome entra sem o domínio no final;
   - em alguns minutos o certificado fica *Issued* e a stack termina.
3. Anote as saídas (*Outputs*) da stack. Elas viram variáveis do GitHub no próximo passo.

Quando o `deploy/bootstrap.yaml` mudar, atualize a stack: selecione `garden-manager-bootstrap`, clique em *Update → Replace existing template*, envie o arquivo novo e mantenha os parâmetros.

## 4. Variáveis e secrets do GitHub

Em *Settings → Secrets and variables → Actions* do repositório:

| Tipo | Nome | Valor |
|---|---|---|
| Secret | `NEON_DATABASE_URL` | Connection string do passo 2 |
| Secret | `JWT_SECRET` | Saída de `openssl rand -base64 48` |
| Variable | `AWS_DEPLOY_ROLE_ARN` | Saída `DeployRoleArn` |
| Variable | `AWS_BACKUP_ROLE_ARN` | Saída `BackupRoleArn` |
| Variable | `ARTIFACTS_BUCKET` | Saída `ArtifactsBucketName` |
| Variable | `BACKUPS_BUCKET` | Saída `BackupsBucketName` |
| Variable | `CERTIFICATE_ARN` | Saída `CertificateArn` |
| Variable | `API_DOMAIN` | `api.<dominio>` |

Os workflows de deploy e de backup ficam parados até `AWS_DEPLOY_ROLE_ARN` e `AWS_BACKUP_ROLE_ARN` existirem.

## 5. Primeiro deploy e DNS da API

1. Em *Actions → backend-deploy → Run workflow*, rode o workflow no `master`. Ele:
   - roda os testes;
   - aplica as migrations no Neon;
   - publica a stack `garden-manager`;
   - confere o `/healthz` na URL padrão do API Gateway.
2. Na stack `garden-manager` do CloudFormation, copie a saída `ApiDomainTarget`, no formato `d-xxxx.execute-api.us-east-1.amazonaws.com`.
3. No Registro.br, crie o CNAME `api` apontando para esse valor.
4. Confira:

   ```bash
   curl https://api.<dominio>/healthz
   ```

A partir daqui, todo push no `master` que mexa em `backend/` ou `deploy/` publica sozinho.

## 6. Kill-switch no budget

1. Copie a saída `BillingAlertsTopicArn` da stack `garden-manager`.
2. Edite o budget `garden-manager-monthly`. No alerta de **100% Actual**, adicione esse tópico em *Amazon SNS alerts*.

Se o gasto líquido do mês chegar a US$5, a Lambda `garden-manager-kill-switch` zera a concorrência reservada da API. Daí em diante o Lambda recusa as invocações e a API responde erro até alguém reverter.

Para testar, publique uma mensagem qualquer no tópico pelo console do SNS. A API passa a falhar, e o [comando de reversão](#reverter-o-kill-switch) a traz de volta.

### Reverter o kill-switch

Primeiro, descubra o que gerou o gasto, pelo *Cost Explorer* filtrado pela tag `project`. Depois rode:

```bash
aws lambda delete-function-concurrency --function-name garden-manager-api --region us-east-1
```

Pelo console, o caminho é *Lambda → garden-manager-api → Configuration → Concurrency → Edit → Use unreserved account concurrency*.

## Operação

### Migrations

O workflow aplica as migrations **antes** de publicar o código novo. Por isso, cada migration precisa funcionar com a versão da API que ainda está no ar. Por exemplo:

- primeiro adicionar uma coluna nova como opcional;
- remover colunas só depois de um deploy em que o código já não as usa.

Para testar uma migration arriscada, crie um *branch* do banco no Neon e rode-a contra ele antes do merge.

### Rollback do código

Rode de novo o workflow `backend-deploy` a partir do commit anterior: faça `git revert` e push no `master`. Migrations não são desfeitas automaticamente. Se for preciso, desfaça a última migration manualmente, de dentro de `backend/`: `DATABASE_URL="<connection string do Neon>" go run ./cmd/migrate down`. Use `version` no lugar de `down` para ver a versão atual do banco.

### Backups

O workflow `db-backup` roda todo dia às 03:00 (horário de Brasília). Ele grava um `pg_dump` em formato custom em `s3://<BACKUPS_BUCKET>/daily/`, e cada arquivo fica guardado por 30 dias. O Neon free também permite restaurar qualquer ponto das últimas 6 horas, pelo próprio console.

Para restaurar um dump, prefira um branch novo do Neon e confira os dados antes de apontar a API para ele:

1. Baixe o dump:

   ```bash
   aws s3 cp s3://<BACKUPS_BUCKET>/daily/<arquivo>.dump garden-manager.dump
   ```

2. Restaure no banco de destino:

   ```bash
   docker run --rm -i -e DATABASE_URL="<connection string de destino>" postgres:18-alpine sh -c 'pg_restore --no-owner --no-privileges --clean --if-exists -d "$DATABASE_URL"' < garden-manager.dump
   ```

### Logs

Os logs ficam no CloudWatch Logs, no grupo `/aws/lambda/garden-manager-api`, com retenção de 14 dias.

A API registra em JSON os erros que respondem `500`: o cliente recebe só "erro interno" e o detalhe fica no log, com `level` `ERROR`, `msg` `erro interno`, `method`, `route` (o padrão da rota, como `GET /api/v1/environments/{id}`) e `error`. Para encontrá-los, abra o grupo em *CloudWatch → Log groups* (região **us-east-1**), clique em *Search all log streams* e filtre por:

```
{ $.level = "ERROR" }
```

Requisições com outros status e o tempo de resposta não são registrados; cada execução tem só as linhas `START`, `END` e `REPORT` da própria AWS.

## Migração para o plano pago

Antes do fim dos 6 meses do Free plan, ou quando os créditos acabarem:

1. Em *Billing*, faça o upgrade para o **Paid plan**. Sem o upgrade, a conta é encerrada.
2. Confira se os dois budgets, o Cost Anomaly Detection e o alarme continuam ativos.
3. O custo esperado continua perto de zero, então o teto de US$5 e o kill-switch podem ficar como estão. Se o *Cost Explorer* mostrar um custo recorrente maior que o previsto, investigue antes de subir o teto.
