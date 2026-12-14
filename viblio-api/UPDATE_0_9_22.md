# Atualização da API Viblio `0.9.22`

## O que muda nesta versão
- **Bloqueio e liberação de chat pelo administrador:** nova coluna `is_locked` em `public.viblio_club_stages` e endpoint `PATCH /v1/clubs/{c}/stages/{identifier}/lock` para bloquear/liberar conversas a qualquer momento (inclusive após a data agendada), revogando o SSE de membros comuns em tempo real ao bloquear.
- **Entrada antecipada do administrador:** administradores do clube podem abrir, acompanhar SSE e enviar mensagens em chats bloqueados ou agendados para o futuro sem vazar mensagens no feed nem nos contadores de não lidas para membros comuns até a liberação.
- **Limpeza de mensagens da etapa:** novo endpoint `DELETE /v1/clubs/{c}/stages/{identifier}/messages` (somente administradores em leitura ativa) para apagar todas as mensagens e cursores de leitura de uma etapa específica.

## Migração SQL necessária
- `020_club_stage_lock.sql` (aditiva e repetível — aplicada automaticamente pelo atualizador).

## Como atualizar no servidor Debian
```bash
python3 ~/atualizar-viblio.py --zip ~/viblio-api-0.9.22.zip
```
