# Diagnostic export format — v5 (AutoDiag 0.4.0-alpha1)

Each exported ZIP contains:

- `manifest.json` — format/app/session metadata;
- `vehicle.json` — vehicle identity fields, VIN masked by default;
- `adapter.json` — adapter, transport, protocol, latency and connection state;
- `platform-assessment.json` — adapter capability assessment and local diagnostic findings;
- `vehicle-package.json` — resolved Vehicle Package, expected networks/modules/features;
- `protocol-scan.json` — explicit ELM protocol scan results when available;
- `data-quality.json` — read states, PID availability, stale suppression and raw-log truncation flags;
- `engine-status.json` — MIL, fuel-system status and related engine state;
- `supported-pids.json` — declared and empirically detected PID support;
- `dtc.json` — confirmed/pending/permanent DTC plus read states;
- `freeze-frame.json` — freeze-frame trigger and values;
- `symptoms.json` — tester symptoms/notes;
- `session-events.json` — scan/connection/recovery/session events;
- `live-data.csv` — only fresh sampled live values;
- `raw-obd.log` — raw adapter exchange, up to the in-memory 100k event limit for this alpha;
- `summary.txt` — human-readable summary.

The format deliberately distinguishes:

- empty data returned by ECU;
- unsupported service/PID;
- BUS/CAN communication error;
- timeout/transport error;
- not read.

An empty DTC list is therefore not automatically equivalent to “no faults”.
