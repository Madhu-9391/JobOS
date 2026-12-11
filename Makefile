.PHONY: up down logs models ps reset build prod-up prod-down prod-logs prod-ps

up: ## Start all infra + app containers (builds backend/frontend images on first run)
	@test -f .env || cp .env.example .env
	@chmod +x scripts/*.sh
	@./scripts/generate-secrets.sh .env
	docker compose up -d --build

down: ## Stop all containers (keeps data volumes)
	docker compose down

logs: ## Tail logs from every service
	docker compose logs -f

ps: ## Show container status
	docker compose ps

models: ## Pull the local LLM + embedding models into Ollama (one-time, several GB download)
	docker compose exec ollama ollama pull $${OLLAMA_CHAT_MODEL:-llama3.1:8b}
	docker compose exec ollama ollama pull $${OLLAMA_EMBED_MODEL:-nomic-embed-text}

reset: ## DANGER: wipe all local data (postgres, redis, minio, rabbitmq, ollama models)
	docker compose down -v

backup: ## Back up Postgres + MinIO data to ./backups/<timestamp>/
	./scripts/backup.sh

restore: ## Restore a backup: make restore TIMESTAMP=20260728-030000
	./scripts/restore.sh $(TIMESTAMP)

build:
	docker compose build

# --- Production (Caddy + automatic TLS, no direct host exposure of core-api/frontend) ---

prod-up: ## Deploy with TLS after disposable integration gate succeeds
	python3 scripts/release-evidence.py check
	@test "$${JOBOS_CONFIRM_DEPLOYMENT:-}" = YES || (echo "Set JOBOS_CONFIRM_DEPLOYMENT=YES after reviewing staging/security acceptance and deployment configuration." && exit 1)
	python3 scripts/check-compose-source.py
	@test -f .env || cp .env.example .env
	@chmod +x scripts/*.sh
	@./scripts/generate-secrets.sh .env
	@grep -q '^DOMAIN=.\+' .env || (echo "Set DOMAIN in .env to your real domain name (pointed at this server's IP) before running prod-up." && exit 1)
	docker compose -f docker-compose.yml -f docker-compose.prod.yml config --quiet
	@bash -o pipefail -c 'docker compose -f docker-compose.yml -f docker-compose.prod.yml config --format json | python3 scripts/production-preflight.py'
	sudo ./scripts/apply-automation-egress-firewall.sh
	docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build --wait
	@echo "Caddy is provisioning a Let's Encrypt certificate for your domain now - this can take up to a minute on first run."

prod-down: ## Stop the production stack (keeps data volumes)
	docker compose -f docker-compose.yml -f docker-compose.prod.yml down

prod-logs: ## Tail logs from the production stack, including Caddy's TLS provisioning
	docker compose -f docker-compose.yml -f docker-compose.prod.yml logs -f

prod-ps: ## Show production container status
	docker compose -f docker-compose.yml -f docker-compose.prod.yml ps

.PHONY: release-check
release-check: ## Run disposable full build and integration checks (never on production)
	bash scripts/release-check.sh
