# Atualização da API Viblio `0.9.9.8`

## O que muda nesta versão
- **Ordem manual na estante do amigo:** `GET /v1/friends/{other}/library` respeita a ordem manual configurada pelo amigo (`SHELF_MANUAL_ORDER:<tipo>`) sem expor preferências privadas, com desempate alfabético insensível a acentos.
- **Comparativo completo com o amigo:** novo endpoint `GET /v1/friends/{other}/compare` (somente amigos aceitos, somente leitura) com resumo de notas em livros em comum, autores/gêneros em comum, livros sendo lidos juntos e lista completa de obras compartilhadas.
- **Clube — Tag de spoiler e reações nas mensagens:** suporte a `has_spoiler` em comentários de etapas (mascarando citações em `reply_to`), mais endpoints `PUT`/`DELETE /v1/clubs/{club}/stages/{stage}/messages/{message}/reaction` com atualização ao vivo via SSE.
- **Formato do livro (`physical` / `ebook`):** validação opcional do campo `bookFormat` no snapshot sincronizado.

## Migração SQL necessária
- `migrations/018_club_comment_features.sql` (aditiva e idempotente; aplicada automaticamente pelo `atualizar-viblio.py`).

## Como atualizar no servidor Debian
```bash
python3 ~/atualizar-viblio.py --zip ~/viblio-api-0.9.9.8.zip
```
