# Documents control

A scoped "allotted directory" for non-photo/video files.

## Behaviour

- Root: `STORAGE_ROOT/<DOCUMENTS_FOLDER>` (default `Documents`).
- All paths are relative to that folder. `..`, absolute paths and anything resolving outside it return `400`.
- Photo/video extensions are rejected with `415`. That covers jpg, png, heic, webp, raw formats, mp4, mkv, mov, webm and similar (see `documents.py`).
- Uploads stream to `<name>.part` and are renamed atomically. A failed or oversized upload leaves nothing behind.
- Delete removes a file or an **empty** folder. It is disabled with `403` when `DOCUMENTS_ALLOW_DELETE=false`.

## API

All routes need `Authorization: Bearer <token>`.

| Method | Route | Body / query | Result |
| --- | --- | --- | --- |
| GET | `/documents/info` | | folder, allow_delete, max_upload_mb |
| GET | `/documents?path=` | | `{folder, items:[{path,name,is_dir,size,modified}]}` (recursive) |
| POST | `/documents/upload?path=a/b.pdf` | multipart `file` | `{status,path,size}` |
| POST | `/documents/mkdir` | `{"path":"sub"}` | `{status}` or `409` |
| DELETE | `/documents` | `{"path":"a/b.pdf"}` | `{status}`, `404`, `409` (non-empty), `403` |

Errors: `400` bad path, `403` delete disabled, `404` not found, `409` exists / not empty, `413` too large, `415` media file.

## Example

```bash
curl -H "Authorization: Bearer $TOKEN" -F "file=@report.pdf" \
  "http://192.168.1.35:8000/documents/upload?path=Work/report.pdf"
```

## In the app

Documents tab → **Cloud documents** → **Add files** / **New folder** / **Delete**.

Code: `server/backend/documents.py`, `ui/screens/CloudDocumentsSheet.kt`, `data/FileRepository.kt`.
