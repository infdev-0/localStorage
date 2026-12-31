# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/).

## [3.1.0] - 2026-12-31
### Added
- **Documents control**: server routes `/documents`, `/documents/info`, `/documents/upload`, `/documents/mkdir`, `DELETE /documents`, confined to one folder; media files refused (415).
- `.env` switches `DOCUMENTS_FOLDER`, `DOCUMENTS_ALLOW_DELETE`, `DOCUMENTS_MAX_UPLOAD_MB`.
- App: **Cloud documents** sheet on the Documents tab (add files, new folder, delete).
- `docs/REMOTE-ACCESS.md` (free ways to reach the server without a domain) and a README with banner and architecture diagram.
- Repo files: README rewrite, CONTRIBUTING, LICENSE, issue and PR templates, `docs/DOCUMENTS.md`.
### Fixed
- Documents tab: header layout no longer makes `AnimatedVisibility` ambiguous (compile error).
- Client delete calls used `@DELETE` with a body, which Retrofit rejects. Now `@HTTP(method = "DELETE", hasBody = true)`.

## [3.0.0] - 2026-12-30
### Added
- Rust sync engine, Google-Photos-style Gallery, two-arrow sync glyph.
- Resumable uploads, `/tree`, `/thumb` on the server.
- Windows and Linux installers.
