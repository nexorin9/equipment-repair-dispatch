# Equipment Repair Dispatch (English Summary)

A local-first desktop tool for hospital clinical engineering: paste a free-text repair request, get a structured fault card with traceable evidence, confirm the engineering dispatch, and keep a signoff-gated writeback to the authoritative equipment ledger.

- **Runtime**: Java 17 + Maven, single executable jar, local SQLite work state; no inbound HTTP service.
- **Entry points**: `scripts/desktop.sh` (Swing window + system tray) and `scripts/erd.sh` (basis / intake / slice / audit / doctor).
- **Guarantees**: business-key-bound process instances, seven-state transition guard, deterministic decision tables, idempotent outbound calls, pending writeback queue, single model gateway with enum gating, and a three-chain audit export.
- **Verification**: `sh scripts/verify.sh`; see `docs/RUNBOOK.md`, `docs/eval-report.md` and `docs/screenshots/` for real evidence.

Full documentation is in [README.md](README.md).

---

## Follow Us

Scan the QR code to follow our official account for updates and community access:

![Follow Us](qrcode.jpg)