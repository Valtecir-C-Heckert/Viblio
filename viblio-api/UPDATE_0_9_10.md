# Atualização da API Viblio `0.9.10`

## O que muda nesta versão
- **Foto/ícone de perfil (Avatar) sincronizado:** novos endpoints autenticados `PUT /v1/me/avatar`, `DELETE /v1/me/avatar` e `GET /v1/users/{id}/avatar` com validação de imagem via Pillow (limite 4 MB, bloqueio de SVG/formatos inválidos, remoção de EXIF, crop quadrado `256×256` JPEG) e armazenamento persistente em `/data/covers/avatars` (coberto pelo volume de backup existente). O campo `avatar` passa a ser retornado em `/v1/me`, `/v1/friends`, `/v1/friends/people`, `/v1/friends/feed`, `/v1/clubs/{id}`, `/v1/clubs/{id}/feed` e `/v1/clubs/{id}/stages/{stage}/messages`.
- **16 reações nas discussões do clube:** expansão das reações permitidas em `PUT /v1/clubs/{club}/stages/{stage}/messages/{message}/reaction` para `heart`, `clap`, `fire`, `book`, `laugh`, `wow`, `cry`, `think`, `mindblown`, `broken`, `love`, `angry`, `skull`, `eyes`, `star` e `hundred`.
- **Proteção de spoiler no feed do clube:** comentários marcados como spoiler não expõem o texto no resumo do feed do clube.

## Migração SQL necessária
- `migrations/019_avatars_and_club_reactions.sql` (aditiva e idempotente; aplicada automaticamente pelo `atualizar-viblio.py`).

## Como atualizar no servidor Debian
```bash
python3 ~/atualizar-viblio.py --zip ~/viblio-api-0.9.10.zip
```
