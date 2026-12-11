# Atualização da API Viblio `0.9.17`

## O que muda nesta versão
- **Nota do livro visível na estante de amigos:** `GET /v1/friends/{other}/library` passa a incluir o campo validado `rating` (`0.0..5.0` ou `null`, ausente em coleções) na projeção somente leitura para amigos aceitos, alinhando-se ao que já era compartilhado no Feed de amigos e em Comparar livros em comum.
- Campos privados (`notes`, `sessions`, `appearance`, `email`, `coverData`, `snapshot` e metas) continuam estritamente bloqueados.

## Migração SQL necessária
- Nenhuma migração SQL nova nesta versão (compatível com o banco já na `019_avatars_and_club_reactions.sql`).

## Como atualizar no servidor Debian
```bash
python3 ~/atualizar-viblio.py --zip ~/viblio-api-0.9.17.zip
```
