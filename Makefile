COMPOSE_FILE := ops/compose/docker-compose.yml
ENV_FILE     := $(if $(wildcard .env),.env,.env.example)
COMPOSE      := docker compose -f $(COMPOSE_FILE) --env-file $(ENV_FILE)

include $(ENV_FILE)

.DEFAULT_GOAL := help
.PHONY: help env up down reset ps logs psql-source psql-sink check build it

help: ## Lista os comandos
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-14s\033[0m %s\n", $$1, $$2}'

env: ## Cria o .env a partir do .env.example
	@test -f .env && echo ".env já existe" || (cp .env.example .env && echo ".env criado")

up: ## Sobe os bancos e espera ficarem saudáveis
	$(COMPOSE) up -d --wait

down: ## Para os containers (mantém os dados)
	$(COMPOSE) down

reset: ## Apaga os volumes e sobe do zero (reexecuta os scripts de init)
	$(COMPOSE) down -v
	$(COMPOSE) up -d --wait

ps: ## Estado dos containers
	$(COMPOSE) ps

logs: ## Acompanha os logs
	$(COMPOSE) logs -f

psql-source: ## psql na origem como admin
	$(COMPOSE) exec source-db psql -U postgres -d $(SOURCE_DB)

psql-sink: ## psql no destino como admin
	$(COMPOSE) exec sink-db psql -U postgres -d $(SINK_DB)

check: ## Verifica a configuração de replicação da origem
	@$(COMPOSE) exec -T source-db psql -U postgres -d $(SOURCE_DB) -c "SHOW wal_level;"
	@$(COMPOSE) exec -T source-db psql -U postgres -d $(SOURCE_DB) -c "SELECT pubname, puballtables FROM pg_publication;"
	@$(COMPOSE) exec -T source-db psql -U postgres -d $(SOURCE_DB) -c "SELECT schemaname, tablename FROM pg_publication_tables ORDER BY 1, 2;"
	@$(COMPOSE) exec -T source-db psql -U postgres -d $(SOURCE_DB) -c "SELECT rolname, rolreplication FROM pg_roles WHERE rolname = '$(SOURCE_USER)';"

dev: ## Roda o app em dev mode com as variáveis do .env
	./mvnw -q install -DskipTests
	set -a && . ./$(ENV_FILE) && set +a && ./mvnw -pl modules/muninn-app quarkus:dev

build: ## Build + testes unitários
	./mvnw clean verify

it: ## Build + testes de integração (Testcontainers)
	./mvnw clean verify -DskipITs=false