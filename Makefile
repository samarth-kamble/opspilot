
.DEFAULT_GOAL := help

MVN := ./mvnw -B -ntp
PNPM := pnpm
COMPOSE := docker compose

SERVICE ?= identity-service

SERVICES := api-gateway identity-service monitoring-service incident-service ai-agent-service recovery-service notification-service

.PHONY: help setup \
        infra-up infra-down infra-stop infra-status infra-logs \
        build-backend test-backend \
        build-web dev-web \
        build test clean \
        run-service ai-status status

## Help
help:
	@echo "OpsPilot Development Commands"
	@echo ""
	@echo "  make setup          Install frontend dependencies"
	@echo "  make infra-up       Start Docker infrastructure"
	@echo "  make infra-down     Remove infrastructure containers"
	@echo "  make infra-stop     Stop infrastructure"
	@echo "  make infra-status   Check container status"
	@echo "  make infra-logs     View infrastructure logs"
	@echo "  make build-backend  Build all Spring Boot services"
	@echo "  make test-backend   Test all Spring Boot services"
	@echo "  make build-web      Build Next.js application"
	@echo "  make dev-web        Start Next.js development server"
	@echo "  make run-service SERVICE=identity-service"
	@echo "  make build          Build backend and frontend"
	@echo "  make test           Run backend tests"
	@echo "  make ai-status      Check installed Ollama models"
	@echo "  make status         Check development environment"
	@echo "  make clean          Clean generated build files"

## Setup
setup:
	$(PNPM) install

## Docker infrastructure
infra-up:
	$(COMPOSE) up -d

infra-down:
	$(COMPOSE) down

infra-stop:
	$(COMPOSE) stop

infra-status:
	$(COMPOSE) ps

infra-logs:
	$(COMPOSE) logs -f

## Backend
build-backend:
	$(MVN) clean verify

test-backend:
	$(MVN) test

run-service:
	@if [ -z "$(filter $(SERVICE),$(SERVICES))" ]; then \
		echo "Invalid service: $(SERVICE)"; \
		exit 1; \
	fi
	$(MVN) -pl services/$(SERVICE) spring-boot:run

## Frontend
dev-web:
	cd apps/web && $(PNPM) dev

build-web:
	cd apps/web && $(PNPM) build

## Combined commands
build: build-backend build-web

test: test-backend

## AI
ai-status:
	ollama list
	ollama ps

## Environment
status:
	@java --version
	@./mvnw --version
	@node --version
	@pnpm --version
	@docker --version
	@ollama --version
	@$(COMPOSE) ps

## Cleanup
clean:
	$(MVN) clean
	rm -rf apps/web/.next
