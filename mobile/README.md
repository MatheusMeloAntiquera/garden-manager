# Garden Manager - Mobile

Aplicativo Android desenvolvido em Kotlin com Jetpack Compose. O design das telas está em [`design/`](design/README.md).

## Estado atual

- Entrar, criar conta e sair, com renovação automática da sessão (refresh token).
- Perfil com os dados da conta e escolha de tema (do sistema, claro ou escuro).
- Aba Ambientes:
  - saudação com o primeiro nome do usuário;
  - cards com a quantidade de plantas ativas e de manutenções atrasadas de cada ambiente;
  - criar, editar, arquivar (desativar), reativar e excluir ambientes, com aviso de "Salvando…" e mensagem de confirmação;
  - os ambientes arquivados ficam em "Ver arquivados", no fim da lista.
- Aba Plantas:
  - busca por apelido ou espécie, filtros por ambiente e "Arquivadas", com a lista carregada aos poucos ao rolar;
  - o card de um ambiente abre a aba já filtrada; o lápis do card abre a edição do ambiente;
  - detalhe da planta com espécie, família, categoria, observações, última rega, próximas manutenções e histórico;
  - criar, editar, arquivar (desativar), reativar e excluir plantas, com a espécie escolhida por busca no catálogo.
- Detalhe da planta com a linha "Última rega" e o botão Regar, e os botões Registrar (manutenção feita) e Agendar; tocar num agendamento abre as ações dele (concluir, editar, excluir) e tocar numa execução do "Histórico" abre o detalhe do registro, com os botões Editar e Excluir. Planta arquivada mostra a última rega, mas não tem Regar, Registrar nem Agendar e fica só para leitura.
- Aba Agenda:
  - abas Pendentes e Histórico, com a lista carregada aos poucos ao rolar;
  - só aparecem agendamentos e registros de plantas ativas (a API filtra com `plant_active=true`);
  - pendentes agrupadas em Atrasadas (com a quantidade), Esta semana e Mais tarde; o ✓ conclui abrindo o registro já preenchido com o tipo e as observações do agendamento;
  - agendar, registrar, editar e excluir manutenções, com aviso de "Salvando…" e mensagem de confirmação; o agendamento concluído sai dos pendentes e vira registro no histórico.
- Aba Regas (a rega é um registro próprio, separado das manutenções, e não tem observações):
  - aba Plantas: as plantas ativas com "Última rega há X dias" ou "Nunca regada", primeiro as nunca regadas e depois da rega mais antiga para a mais recente;
  - o botão de regar registra a rega na hora, sem formulário, e mostra "Rega registrada" com "Desfazer", que exclui a rega criada;
  - aba Histórico: as regas das plantas ativas, da mais recente para a mais antiga, carregadas aos poucos ao rolar; tocar numa rega abre a edição da data e da hora (que não podem estar no futuro) e o botão de excluir, com confirmação.

## Stack

Kotlin, Jetpack Compose (Material 3), Navigation Compose, Hilt, Retrofit + OkHttp + kotlinx.serialization, DataStore e Tink (os tokens ficam criptografados com uma chave do Android Keystore). Arquitetura MVVM: `ViewModel` com `StateFlow` e repositórios. As versões ficam em [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Estrutura

```
app/src/main/java/com/matheusantiquera/gardenmanager/
├── core/
│   ├── designsystem/   # tema "Musgo" (claro e escuro), tipografia Manrope e componentes
│   ├── network/        # clientes HTTP, token no header, renovação em 401, erros da API
│   ├── datastore/      # tokens criptografados e preferências (tema)
│   ├── session/        # estado da sessão (carregando, logado, deslogado)
│   ├── di/             # módulos do Hilt
│   └── ui/             # texto de tela (UiText) e máscara de data
├── data/auth/          # AuthApi/UserApi, DTOs e AuthRepository
├── feature/            # uma pasta por funcionalidade (auth, environment, plant, maintenance, schedule, watering, profile)
└── navigation/         # rotas e grafos (autenticação x app logado)
```

## Requisitos

- [Android Studio](https://developer.android.com/studio) (traz o JDK 21 e o SDK).
- JDK 17 ou superior para rodar o Gradle pela linha de comando. O JDK embutido no Android Studio (`<pasta do Studio>/jbr`) serve.
- SDK Android com a plataforma 37 (o Gradle instala sozinho se as licenças já foram aceitas).

## Rodando

1. Suba a API local (veja o [README do backend](../backend/README.md)): `make db-up`, `make migrate-up` e `make run`, que sobe em `http://localhost:8080`.

2. Com o celular conectado por USB (depuração USB ligada), faça o app enxergar o `localhost` do computador:

   ```bash
   adb reverse tcp:8080 tcp:8080
   ```

3. Instale o app:

   ```bash
   ./gradlew installDebug
   ```

   Ou gere só o APK, em `app/build/outputs/apk/debug/app-debug.apk`:

   ```bash
   ./gradlew assembleDebug
   ```

### Sem USB (APK copiado para o celular)

O celular e o computador precisam estar na mesma rede Wi-Fi. Aponte o build de debug para o IP do computador, em `mobile/local.properties` (arquivo fora do git), e gere o APK:

```properties
apiBaseUrl=http://192.168.0.11:8080/api/v1/
```

Você também pode passar `-PapiBaseUrl=...` ao `./gradlew assembleDebug`. Se o computador mudar de IP, gere o APK de novo. No Windows, libere a porta 8080 no firewall para a rede privada.

Se o `JAVA_HOME` do seu sistema for anterior ao JDK 17, aponte-o para o JDK do Android Studio antes de rodar o `./gradlew`.

No build de **debug**, a API é `http://localhost:8080/api/v1/`, a menos que você configure outra URL (HTTP sem TLS é liberado só no debug).

## Release

O build de release usa a API publicada (veja [docs/deploy.md](../docs/deploy.md)) e só aceita HTTPS. A URL fica numa propriedade separada da de debug, em `mobile/local.properties`:

```properties
releaseApiBaseUrl=https://api.seudominio.com.br/api/v1/
```

Você também pode passar `-PreleaseApiBaseUrl=...` ao Gradle. Sem ela, o build de release falha.

### Assinatura

1. Gere o keystore uma única vez e guarde-o fora do repositório (perder o arquivo ou a senha impede publicar atualizações do app):

   ```bash
   keytool -genkeypair -v -keystore garden-manager-release.jks -alias garden-manager -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Crie `mobile/keystore.properties` (fora do git), com o caminho relativo à pasta `mobile/` ou absoluto:

   ```properties
   storeFile=../../keys/garden-manager-release.jks
   storePassword=...
   keyAlias=garden-manager
   keyPassword=...
   ```

3. Gere o APK assinado, em `app/build/outputs/apk/release/app-release.apk` (ou o AAB da Play Store com `bundleRelease`):

   ```bash
   ./gradlew assembleRelease
   ```

Sem o `keystore.properties`, o release sai sem assinatura e não instala no celular.

## Testes

```bash
./gradlew test
```

## Licenças

A fonte Manrope é distribuída sob a SIL Open Font License ([`licenses/Manrope-OFL.txt`](licenses/Manrope-OFL.txt)).
