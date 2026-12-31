# Contributing

1. Fork, then branch: `git checkout -b feature/my-change`.
2. Keep changes additive: do not alter existing dependency definitions or build wiring unless needed.
3. Backend: `cd server/backend && pip install -r requirements.txt`, then run `uvicorn main:app --port 8000`.
4. Engine: `cd engine && cargo test --lib`.
5. App: every push is built by CI (see the **Actions** tab); check the run is green.
6. Open a pull request using the template. Describe what you tested and what you could not.

Never commit `.env`, `data/`, API keys or PINs. Report security issues privately to the maintainer, not in a public issue.
