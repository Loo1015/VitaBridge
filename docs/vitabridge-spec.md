# VitaBridge Architecture & Sync Contract (`schema_version = 1`)

> [!NOTE]
> **Scope & Current Status (v0.1.0-beta.1)**
> This document is the **historical Phase 1–3 design reference** for the local JSONL & Webhook `VitaBridgeEnvelope v1` contract. Three key behaviors evolved in shipping `v0.1.0-beta.1`:
> 1. **Online Remote MCP Server & Read-Only REST API (`/v1/*`)**: Not covered here — see the live self-describing guide at [`https://api.vitabridge.org/v1/health/guide`](https://api.vitabridge.org/v1/health/guide) (and `vitabridge-server/contracts/openapi.v1.json`). **GPS `route` coordinates, raw minute/second sensor arrays, and Bluetooth MAC addresses are strictly stripped before cloud upload** (any `route` field in examples below applies only to optional local envelope drafts).
> 2. **Daily Append-Only JSONL Export**: SAF file export now writes daily `<yyyy-MM-dd>.jsonl` files (instead of `sync/<date>/<timestamp>.json`).
> 3. **Local Folder Only**: Choose a local internal storage directory (do **not** pick Google Drive directly via SAF, which fails while backgrounded; use Syncthing / FolderSync instead — see [`VITABRIDGE_COMPATIBILITY_FAQ.md`](VITABRIDGE_COMPATIBILITY_FAQ.md)).

VitaBridge is an opinionated open-source fork of [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) (AGPL-3.0) built to act as a **personal health data hub** on Android:

1. **Upstream-friendly BLE & device fixes**: keep Gadgetbridge's local device drivers intact for clean `upstream` merges while fixing practical wearable/scale gaps (such as Xiaomi MIBCS 8-hour time drift and full Health Connect body composition writes).
2. **Health Connect as Standard Metrics Hub**: aggregate metrics from Gadgetbridge-managed devices (scales, bands, watches) AND third-party Health Connect apps (e.g., strength-training apps such as Open Gym) into a single canonical Health Connect record stream.
3. **Real-time Device Event Passthrough + Dual Egress Sinks**: emit instant device events (`scale_weighed`, `morning_wakeup`, `device_synced`) directly from Gadgetbridge without waiting for Health Connect debounce/worker latency, and deliver one shared JSON envelope over **either or both**:
   - **Sink A — Single HTTPS Webhook URL** (real-time self-hosted FastAPI / Cloudflare Tunnel / n8n / Home Assistant / Agent orchestrators).
   - **Sink B — Android SAF File Export** (daily append-only `<yyyy-MM-dd>.jsonl` files written via `ACTION_OPEN_DOCUMENT_TREE` to a local folder; pair with Syncthing / FolderSync for cloud sync).

---

## 1. Build Flavor Isolation (`vitabridge`)

Upstream Gadgetbridge removes `android.permission.INTERNET` in `app/src/main/AndroidManifest.xml` (`tools:node="remove"`) and defaults `BuildConfig.INTERNET_ACCESS = false`.

VitaBridge adds a dedicated `device_type` product flavor **`vitabridge`** alongside `mainline` and `banglejs`:
- Separate `applicationId` (`nodomain.freeyourgadget.vitabridge` or suffix, TBD without colliding with upstream installs so both can co-exist if needed — `.vitabridge` / `nodomain.freeyourgadget.vitabridge`), `versionNameSuffix = "-vitabridge"`, and `BuildConfig.INTERNET_ACCESS = true`.
- Flavor-specific `app/src/vitabridge/AndroidManifest.xml` declares `INTERNET` + `ACCESS_NETWORK_STATE` (and Health Connect read permissions for Phase 2) without altering `mainline` privacy defaults.
- **No personal endpoints, Cloudflare hostnames, bearer tokens, HMAC secrets, or device MAC addresses** are ever committed into source code; all runtime secrets live in user preferences / `EncryptedSharedPreferences`.

---

## 2. Data Sources & Responsibility Split

| Stream | Source | Rationale |
|---|---|---|
| Standard metrics, sleep, heart rate, steps, SpO2, HRV, weight, body composition, workouts | **Android Health Connect** (`Changes API` + aggregate time slices) | Single Source of Truth across Gadgetbridge devices and 3rd-party apps (e.g. Open Gym). Prevents cross-source duplicate ingestion on the backend. |
| Instant triggers & lightweight snapshots (`scale_weighed`, `morning_wakeup`, `device_synced`) | **Gadgetbridge internal events** (`ACTION_NEW_DATA` / device driver hooks) | Avoids 10–30s debounce + WorkManager delay and conveys intent ("just weighed" / "morning wake-up sync completed") that raw Health Connect deltas cannot express. |
| Device metadata (battery, firmware, last sync time) | **Gadgetbridge DB / `GBDevice`** | Health Connect records have no battery/device-state schema. |

---

## 3. Unified Envelope Contract (`VitaBridgeEnvelope v1`)

Both **Sink A (Webhook HTTP `POST`)** and **Sink B (SAF JSON file output)** serialize the exact same UTF-8 JSON object (`schema_version = 1`).

### 3.1 Webhook Transport & Headers (Sink A)

- **Endpoint**: Single user-configured HTTPS URL (`kind` discriminates `"sync"` vs `"event"`).
- **Method**: `POST`
- **Headers**:
  - `Content-Type: application/json; charset=utf-8`
  - `Authorization: Bearer <user_token>` *(omitted only if no token is configured)*
  - `X-VitaBridge-Schema: 1`
  - `X-VitaBridge-Kind: sync | event`
  - `X-VitaBridge-Event: <event_type>` *(present when `kind == "event"`, e.g. `scale_weighed`, `morning_wakeup`, `test_ping`)*
  - `X-VitaBridge-Delivery: <uuid>` *(equals JSON `delivery_id`, use for idempotency)*
  - `X-VitaBridge-Timestamp: <unix_epoch_seconds>`
  - `X-VitaBridge-Signature: sha256=<hex>` *(optional HMAC-SHA256 over `"<timestamp>.<raw_body>"` using user HMAC secret)*

### 3.2 `kind = "sync"` Payload (Health Connect Incremental + Device Snapshot)

```json
{
  "schema_version": 1,
  "delivery_id": "550e8400-e29b-41d4-a716-446655440000",
  "sent_at": "2026-11-29T08:05:12+08:00",
  "timezone": "Asia/Shanghai",
  "kind": "sync",
  "app": {
    "flavor": "vitabridge",
    "version_name": "0.87.0-vitabridge",
    "version_code": 270
  },
  "sync": {
    "mode": "incremental",
    "window_start": "2026-11-28T22:00:00+08:00",
    "window_end": "2026-11-29T08:05:10+08:00",
    "hc_token_before": "token_abc",
    "hc_token_after": "token_def",
    "records": {
      "weight": [
        {
          "hc_id": "hc-uuid-1",
          "client_record_id": "gb-weight-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "weight_kg": 70.45
        }
      ],
      "body_fat": [
        {
          "hc_id": "hc-uuid-2",
          "client_record_id": "gb-body_fat-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "percentage": 18.6
        }
      ],
      "body_water_mass": [
        {
          "hc_id": "hc-uuid-3",
          "client_record_id": "gb-body_water_mass-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "mass_kg": 41.2
        }
      ],
      "lean_body_mass": [
        {
          "hc_id": "hc-uuid-4",
          "client_record_id": "gb-lean_body_mass-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "mass_kg": 57.35
        }
      ],
      "bone_mass": [
        {
          "hc_id": "hc-uuid-5",
          "client_record_id": "gb-bone_mass-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "mass_kg": 3.27
        }
      ],
      "basal_metabolic_rate": [
        {
          "hc_id": "hc-uuid-6",
          "client_record_id": "gb-scale_bmr-Xiaomi-MIBCS-1764374645000",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:54:05+08:00",
          "kcal_per_day": 1609
        }
      ],
      "sleep_sessions": [
        {
          "hc_id": "hc-uuid-7",
          "client_record_id": "gb-sleep-Honor-Band10-1764345600",
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "start_time": "2026-11-28T23:40:00+08:00",
          "end_time": "2026-11-29T07:20:00+08:00",
          "title": null,
          "notes": null,
          "stages": [
            {
              "start_time": "2026-11-28T23:40:00+08:00",
              "end_time": "2026-11-29T00:25:00+08:00",
              "stage": 4
            }
          ]
        }
      ],
      "heart_rate": [
        {
          "hc_id": "hc-uuid-8",
          "client_record_id": null,
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "start_time": "2026-11-29T07:00:00+08:00",
          "end_time": "2026-11-29T07:05:00+08:00",
          "samples": [
            {
              "time": "2026-11-29T07:00:00+08:00",
              "bpm": 62
            }
          ]
        }
      ],
      "resting_heart_rate": [
        {
          "hc_id": "hc-uuid-9",
          "client_record_id": null,
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T07:20:00+08:00",
          "bpm": 56
        }
      ],
      "hrv_rmssd": [
        {
          "hc_id": "hc-uuid-10",
          "client_record_id": null,
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T06:30:00+08:00",
          "rmssd_ms": 48.2
        }
      ],
      "spo2": [
        {
          "hc_id": "hc-uuid-11",
          "client_record_id": null,
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "time": "2026-11-29T06:30:00+08:00",
          "percentage": 98.0
        }
      ],
      "steps": [
        {
          "hc_id": "hc-uuid-12",
          "client_record_id": null,
          "data_origin": "nodomain.freeyourgadget.vitabridge",
          "start_time": "2026-11-29T07:00:00+08:00",
          "end_time": "2026-11-29T08:00:00+08:00",
          "count": 1240
        }
      ],
      "exercise_sessions": [
        {
          "hc_id": "hc-uuid-13",
          "client_record_id": null,
          "data_origin": "com.opengym.app",
          "start_time": "2026-11-29T18:00:00+08:00",
          "end_time": "2026-11-29T19:05:00+08:00",
          "exercise_type": 70,
          "title": "Push Day",
          "notes": null,
          "segments": [
            {
              "start_time": "2026-11-29T18:05:00+08:00",
              "end_time": "2026-11-29T18:06:00+08:00",
              "segment_type": 4,
              "repetitions": 10
            }
          ],
          "route_status": null,
          "route": []
        }
      ],
      "active_calories_burned": [
        {
          "hc_id": "hc-uuid-14",
          "client_record_id": null,
          "data_origin": "com.opengym.app",
          "start_time": "2026-11-29T18:00:00+08:00",
          "end_time": "2026-11-29T19:05:00+08:00",
          "kcal": 310.5
        }
      ],
      "total_calories_burned": [],
      "distance": [],
      "blood_pressure": [
        {
          "hc_id": "hc-uuid-15",
          "client_record_id": null,
          "data_origin": "com.vendor.bp",
          "time": "2026-11-29T08:00:00+08:00",
          "systolic_mmhg": 118.0,
          "diastolic_mmhg": 76.0,
          "body_position": 2,
          "measurement_location": 3
        }
      ],
      "blood_glucose": [
        {
          "hc_id": "hc-uuid-16",
          "client_record_id": null,
          "data_origin": "com.vendor.cgm",
          "time": "2026-11-29T08:02:00+08:00",
          "level_mmol_l": 5.4,
          "level_mg_dl": 97.2,
          "specimen_source": 2,
          "meal_type": 0,
          "relation_to_meal": 2
        }
      ],
      "body_temperature": [],
      "skin_temperature": [],
      "respiratory_rate": [],
      "vo2_max": [],
      "hydration": [],
      "elevation_gained": [],
      "speed": []
    },
    "deletions": [
      {
        "hc_id": "hc-uuid-deleted"
      }
    ]
  },
  "devices": [
    {
      "name": "Honor Band 10",
      "type": "fitness_band",
      "address_hash": "sha256_prefix_optional",
      "battery_percent": 74,
      "state": "initialized"
    }
  ]
}
```

### 3.3 `kind = "event"` Payload (Real-time Triggers)

Supported `event.type` values:
- `scale_weighed`: emitted immediately when a stabilized weight / body-composition reading is persisted (includes immediate `snapshot` values so the backend does not have to wait for Health Connect backfill).
- `morning_wakeup`: emitted once per morning window when sleep/band morning data sync completes.
- `device_synced`: generic device data arrival trigger after debounce.
- `test_ping`: triggered manually from settings UI ("Test Webhook").

```json
{
  "schema_version": 1,
  "delivery_id": "7f3f2c11-9d2a-4b4e-8f55-1234567890ab",
  "sent_at": "2026-11-29T07:54:07+08:00",
  "timezone": "Asia/Shanghai",
  "kind": "event",
  "event": {
    "type": "scale_weighed",
    "occurred_at": "2026-11-29T07:54:05+08:00",
    "device": {
      "name": "MIBCS",
      "type": "scale"
    },
    "payload": {
      "weight_kg": 70.45,
      "impedance_ohm": 486,
      "body_fat_percent": 18.6,
      "body_water_percent": 58.5,
      "muscle_mass_kg": 31.4,
      "bone_mass_kg": 3.27,
      "bmr_kcal": 1609
    }
  }
}
```

### 3.4 Idempotency, Error Receipts, Summary Mode & SAF File Naming (Sink B)

- **HTTP 200 JSON error receipts**: Serverless/low-code endpoints (such as Google Apps Script) sometimes return HTTP `200` even on application errors. For `2xx` responses whose body is a JSON object containing strict boolean `"ok": false`, VitaBridge treats the delivery as failed (does **not** advance the Health Connect cursor) and surfaces `"error"` / `"message"` in status and delivery logs. Optional `"code": 401/403` or `"retryable": false` marks a permanent failure; otherwise it is treated as retryable. Empty bodies, plain text, and any JSON without `"ok": false` remain treated as success.
- **High-frequency raw records & optional exclusions**: Per-minute Health Connect writers (e.g., Huawei GT 5 writing ~500 `active_calories_burned` records/day) keep raw `sync` payloads accurate for interval aggregation. Receivers that want smaller raw payloads can exclude selected types under **Webhook → Advanced settings → Exclude high-frequency types** without changing the v1 schema.
- **Optional `kind = "summary"` mode**: Users can switch **Webhook → Advanced settings → Payload format** to **Daily summary snapshot (lightweight)**. VitaBridge then sends pre-aggregated records (`daily_summary`, `sleep_session`, `body_composition`, `exercise_session`, `vital_point`) inside `summary: { window_days, date_start, date_end, records: [...] }`, keyed idempotently by `(record_type, record_key)` and `local_date`. This mode also works on devices without Health Connect.
- **Webhook idempotency**: receivers should deduplicate deliveries by `delivery_id` and upsert health records by `(record_type, hc_id)` (falling back to `(data_origin, client_record_id)` or `time` if `hc_id` is absent in instant snapshots).
- **Cursor safety**: VitaBridge tracks an independent Health Connect `ChangesToken` per egress sink (`webhook` vs `saf`), advancing each cursor only after its own sink succeeds so temporary Webhook downtime never stalls SAF export.
- **Complementary Dual-Webhook Pattern (OpenGym + VitaBridge)**: Jetpack `connect-client:1.1.0` exposes session timing, type, `title`, `notes`, calories, and `ExerciseSegment` (`segment_type`, `repetitions`), but not per-set lifted load (`kg`). Backends desiring per-set load analytics should receive both OpenGym's native Webhook (for fine-grained set/weight progression) and VitaBridge's Webhook (for unified Health Connect attendance, vitals, sleep, and body composition).
- **SAF output layout**: inside the user-picked tree URI:
  - `sync/<yyyy-MM-dd>/<timestamp>_<delivery_id_short>.json`
  - `events/<yyyy-MM-dd>/<timestamp>_<event_type>_<delivery_id_short>.json`

---

## 4. FastAPI Receiver Sketch (Reference for Downstream Backend)

```python
from typing import Literal, Union
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

class SyncEnvelope(BaseModel):
    schema_version: Literal[1]
    delivery_id: str
    sent_at: str
    timezone: str
    kind: Literal["sync"]
    sync: dict
    devices: list[dict] = []

class EventEnvelope(BaseModel):
    schema_version: Literal[1]
    delivery_id: str
    sent_at: str
    timezone: str
    kind: Literal["event"]
    event: dict

VitaBridgePayload = Union[SyncEnvelope, EventEnvelope]
```

Using a Pydantic v2 discriminated union (`Field(discriminator="kind")`) routes both `sync` and `event` cleanly behind one `@app.post("/webhook")` endpoint.

---

## 5. Implementation Phases

- **Phase 1 (Current — Foundation & Core Bug Fixes)**:
  1. Add `vitabridge` product flavor with `INTERNET_ACCESS = true` and flavor `AndroidManifest.xml`.
  2. Fix Xiaomi MIBCS 8-hour timestamp drift in `MiCompositionScaleDeviceSupport` (`CHARACTERISTIC_CURRENT_TIME` sync + clean unit tests).
  3. Complete Health Connect writes for MIBCS body composition (`BodyFatRecord`, `BodyWaterMassRecord`, `LeanBodyMassRecord`, `BoneMassRecord`, `BasalMetabolicRateRecord`) alongside existing `WeightRecord`.
- **Phase 2 (Health Connect Reader + Dual Egress)**:
  - Implement Health Connect `Changes API` incremental reader (`READ_*` + `READ_HEALTH_DATA_IN_BACKGROUND`), `WorkManager` periodic & event-triggered upload, unified `VitaBridgeEnvelope` serializer, Sink A (Webhook HTTP client + HMAC + retry queue), and Sink B (SAF tree JSON exporter).
- **Phase 3 (Apple-minimalist Light UI Polish)**:
  - Custom VitaBridge branding/icon, pill Navigation Drawer polish, card lists, and non-destructive device discovery filter/pinning.
