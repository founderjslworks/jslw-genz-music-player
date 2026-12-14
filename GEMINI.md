# GEMINI.md — GEN-Z Music (Android)

Owner: Partho Ghosh · JSL WORKS PVT LTD · www.jslworks.in. Proprietary — see `LICENSE`.

## Rules
- Never push to `main`: work on a branch and open a pull request.
- This repo is **public**: never add keys, passwords, PINs, engine jars or `.jslw` format internals.
- Every change gets a `CHANGELOG.md` entry and a version bump in `app/build.gradle.kts`.
- Keep the visible line "Proprietary software of JSL WORKS PVT LTD" · "Made in India with ❤" · "Partho Ghosh".

## Token-efficient work (Claude & Gemini)
- Read a file before editing it; don't re-read it unless it changed.
- Skip files over 100 KB unless the task needs them; use targeted searches (grep) and partial reads.
- Make small targeted edits; never rewrite a whole file to change a few lines.
- Think first, then act: plan the change before writing code.
- Short replies: no openers, no recaps, no filler.
- Never guess APIs, versions, flags, package names or commit SHAs; check the code or docs first.
- Run tests / CI before saying a task is done.
- One chat per task; start with a short handoff (repo, what's done, what's needed).
- Batch requests into one build (ask "anything else?" before building).
