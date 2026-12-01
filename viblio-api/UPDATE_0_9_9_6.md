# Atualizar API 0.9.8 → 0.9.9.6

Substitui a validade fixa de 30 dias das sessões autenticadas por **sessão deslizante (sliding expiration) de 90 dias de inatividade**, renovada automaticamente a cada 24 horas de uso ativo. Não há nenhuma migração SQL nova (preserva todas as 17 migrações anteriores).

## O que muda

- **Sessões deslizantes (`app/accounts.py`)**:
  - Novas sessões nascem com validade de **90 dias** (`SESSION_TTL = 90 days`).
  - Em `lookup(...)`, sessões válidas com menos de `89 dias` restantes são estendidas automaticamente para `+90 dias` (no máximo 1 `UPDATE` a cada 24 horas por sessão, sem sobrecarga no PostgreSQL).
  - Sessões já ativas no banco também passam a ser renovadas automaticamente no próximo acesso autenticado.
  - Logout (`/v1/auth/logout`), reset de senha (`/v1/auth/reset-password`) e expiração após 90 dias sem uso continuam revogando o acesso imediatamente.

Contas, biblioteca, progresso, `.env`, capas, metas e planos anuais são preservados.

## Baixar e atualizar no servidor (Debian)

```bash
curl -fsSL -o ~/viblio-api-0.9.9.6.zip \
  https://github.com/Valtecir-C-Heckert/Viblio/releases/download/viblio-v0.9.9.6/viblio-api-0.9.9.6.zip && \
python3 ~/atualizar-viblio.py --zip ~/viblio-api-0.9.9.6.zip --sha256 SHA256_PUBLICADO_COM_ESTE_ZIP
```

## Conferir

```bash
cd /opt/viblio/api
docker compose -p viblio-catalog-api -f compose.api.yaml ps
curl --max-time 10 -fsS http://127.0.0.1:8088/v1/health
```
