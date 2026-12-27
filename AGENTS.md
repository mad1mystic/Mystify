# Agent instructions

Read [`docs/AI_SESSION_STATE.md`](docs/AI_SESSION_STATE.md) for the current work state and [`docs/ROADMAP.md`](docs/ROADMAP.md) before planning changes. Consult [`docs/QUALITY_GATES.md`](docs/QUALITY_GATES.md) for verification requirements.

Treat all existing documentation paths as canonical unless references, workflows and consumers are updated together. Do not interpret a task marked as complete in documentation as proof that tests or physical-device validation passed; rely on actual recorded evidence.

Make changes in a task branch and use a pull request to integrate into the protected `main` branch. Preserve long-lived backup branches and do not discard unmerged work.

This project is a Mystify build based on [K-Task](https://github.com/ceejvfx/ktask) by CJVFX. Open pull requests against the origin repository (`mad1mystic/Mystify`) and name the target explicitly with `--repo mad1mystic/Mystify`; do not target upstream projects.
