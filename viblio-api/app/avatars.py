"""Authenticated user profile avatars stored as bounded 256x256 EXIF-stripped JPEGs."""
import hashlib
import io
import os
import re
import uuid
from pathlib import Path
from fastapi import Depends, HTTPException, Query, Request
from fastapi.responses import Response
from PIL import Image, ImageOps, UnidentifiedImageError

MAX_AVATAR_BYTES = 4 * 1024 * 1024
MAX_AVATAR_PIXELS = 25_000_000
AVATAR_SIZE = 256
AVATAR_HASH_RE = re.compile(r'^[a-f0-9]{32}$')


def avatar_url(user_id, avatar_hash: str | None) -> str:
    if not avatar_hash or not AVATAR_HASH_RE.fullmatch(str(avatar_hash)):
        return ''
    return f'/v1/users/{user_id}/avatar?v={avatar_hash}'


def process_avatar(raw: bytes) -> tuple[str, bytes]:
    if not raw or len(raw) > MAX_AVATAR_BYTES:
        raise HTTPException(413, 'Envie uma imagem de até 4 MB.')
    head = raw[:256].lstrip().lower()
    if head.startswith((b'<svg', b'<?xml', b'<!doctype')):
        raise HTTPException(415, 'Envie uma imagem PNG, JPEG ou WebP.')
    prev_limit = Image.MAX_IMAGE_PIXELS
    try:
        Image.MAX_IMAGE_PIXELS = MAX_AVATAR_PIXELS
        with Image.open(io.BytesIO(raw)) as img:
            if (img.format or '').upper() not in ('JPEG', 'JPG', 'PNG', 'WEBP'):
                raise HTTPException(415, 'Envie uma imagem PNG, JPEG ou WebP.')
            img.verify()
        with Image.open(io.BytesIO(raw)) as img:
            img = ImageOps.exif_transpose(img)
            w, h = img.size
            if w < 16 or h < 16 or w * h > MAX_AVATAR_PIXELS:
                raise HTTPException(400, 'Imagem inválida ou grande demais.')
            if img.mode in ('RGBA', 'LA') or (img.mode == 'P' and 'transparency' in img.info):
                rgba = img.convert('RGBA')
                bg = Image.new('RGBA', rgba.size, (26, 29, 33, 255))
                bg.alpha_composite(rgba)
                rgb = bg.convert('RGB')
            else:
                rgb = img.convert('RGB')
            side = min(rgb.width, rgb.height)
            left = (rgb.width - side) // 2
            top = (rgb.height - side) // 2
            cropped = rgb.crop((left, top, left + side, top + side))
            resized = cropped.resize((AVATAR_SIZE, AVATAR_SIZE), Image.Resampling.LANCZOS)
            out = io.BytesIO()
            resized.save(out, format='JPEG', quality=88, optimize=True)
            jpeg = out.getvalue()
    except HTTPException:
        raise
    except (UnidentifiedImageError, Image.DecompressionBombError, OSError, ValueError):
        raise HTTPException(400, 'Não foi possível ler esta imagem. Escolha outra foto.') from None
    finally:
        Image.MAX_IMAGE_PIXELS = prev_limit
    digest = hashlib.sha256(jpeg).hexdigest()[:32]
    return digest, jpeg


def _cleanup_orphan(db, avatar_dir: Path, old_hash: str | None) -> None:
    if not old_hash or not AVATAR_HASH_RE.fullmatch(old_hash):
        return
    used = db.execute(
        'SELECT 1 FROM public.viblio_users WHERE avatar_hash=%s LIMIT 1',
        (old_hash,),
    ).fetchone()
    if used:
        return
    path = (avatar_dir / f'{old_hash}.jpg').resolve()
    if path.parent == avatar_dir.resolve() and path.is_file():
        try:
            path.unlink()
        except OSError:
            pass


def mount_avatars(app, connect, storage, current, public_user):
    avatar_dir = (Path(storage) / 'avatars').resolve()
    avatar_dir.mkdir(parents=True, exist_ok=True)

    @app.put('/v1/me/avatar')
    async def upload_avatar(request: Request, user=Depends(current)):
        content_type = (request.headers.get('content-type') or '').lower()
        if content_type.startswith('multipart/form-data'):
            form = await request.form()
            file = form.get('file') or form.get('avatar')
            if file is None or not hasattr(file, 'read'):
                raise HTTPException(400, 'Envie um arquivo de imagem.')
            raw = await file.read(MAX_AVATAR_BYTES + 1)
        else:
            raw = await request.body()
        digest, jpeg = process_avatar(raw)
        target = (avatar_dir / f'{digest}.jpg').resolve()
        if target.parent != avatar_dir:
            raise HTTPException(400, 'Caminho inválido.')
        if not target.exists():
            tmp = avatar_dir / f'.{digest}.{uuid.uuid4().hex}.tmp'
            try:
                tmp.write_bytes(jpeg)
                os.replace(tmp, target)
            finally:
                if tmp.exists():
                    try:
                        tmp.unlink()
                    except OSError:
                        pass
        with connect() as db:
            prev = db.execute(
                'SELECT avatar_hash FROM public.viblio_users WHERE id=%s FOR UPDATE',
                (user['id'],),
            ).fetchone()
            old_hash = prev['avatar_hash'] if prev else None
            updated = db.execute(
                'UPDATE public.viblio_users SET avatar_hash=%s WHERE id=%s '
                'RETURNING id,email,is_admin,username,avatar_hash',
                (digest, user['id']),
            ).fetchone()
            if old_hash and old_hash != digest:
                _cleanup_orphan(db, avatar_dir, old_hash)
        return public_user(updated)

    @app.delete('/v1/me/avatar')
    def delete_avatar(user=Depends(current)):
        with connect() as db:
            prev = db.execute(
                'SELECT avatar_hash FROM public.viblio_users WHERE id=%s FOR UPDATE',
                (user['id'],),
            ).fetchone()
            old_hash = prev['avatar_hash'] if prev else None
            updated = db.execute(
                'UPDATE public.viblio_users SET avatar_hash=NULL WHERE id=%s '
                'RETURNING id,email,is_admin,username,avatar_hash',
                (user['id'],),
            ).fetchone()
            if old_hash:
                _cleanup_orphan(db, avatar_dir, old_hash)
        return public_user(updated)

    @app.get('/v1/users/{target_id}/avatar')
    def get_avatar(
        target_id: uuid.UUID,
        v: str | None = Query(default=None, max_length=64),
        user=Depends(current),
    ):
        with connect() as db:
            row = db.execute(
                'SELECT avatar_hash FROM public.viblio_users WHERE id=%s',
                (target_id,),
            ).fetchone()
        avatar_hash = row['avatar_hash'] if row else None
        if not avatar_hash or not AVATAR_HASH_RE.fullmatch(avatar_hash):
            raise HTTPException(404, 'Foto de perfil não encontrada.')
        path = (avatar_dir / f'{avatar_hash}.jpg').resolve()
        if path.parent != avatar_dir or not path.is_file():
            raise HTTPException(404, 'Foto de perfil não encontrada.')
        headers = {}
        if v and v == avatar_hash:
            headers['Cache-Control'] = 'private, max-age=31536000, immutable'
        else:
            headers['Cache-Control'] = 'no-store'
        return Response(content=path.read_bytes(), media_type='image/jpeg', headers=headers)
