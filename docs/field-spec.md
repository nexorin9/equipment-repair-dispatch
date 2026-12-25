# 资产台账字段规范与实体绑定

> 权威源：院内资产台账（`EQUIPMENT_BASE_URL`）。本地 SQLite 只存工作态；两者冲突时以台账为准并留 incident。
> 凭据：`Authorization: Bearer $EQUIPMENT_TOKEN`，只从环境变量读取；`.env.example` 只给键名。

## 1. 实体键与绑定规则

| 实体 | 权威键 | 本机键 | 规则 |
|---|---|---|---|
| 资产 | `asset_code` | `asset_code` | 由台账读回；多命中给候选清单，**选定前不启动流程实例** |
| 工单 | `repair_no` | `repair_no` | 形如 `REQ-<8 位大写字母数字>`，同时是流程实例 `businessKey` |
| 流程实例 | `process_instance_id` | 本地生成 | 同一 `businessKey` 重复启动返回既有实例并累加 `duplicate_starts` |

## 2. 资产读回 · `GET {equipment_base_url}/api/v1/equipment-assets`

| 字段 | 类型 | 必填 | 取值域 / 示例 | 错误语义 |
|---|---|:--:|---|---|
| `asset_code` | string | 是 | `AST-000123` | 缺失即记录不可用 |
| `asset_name` | string | 是 | `病人监护仪` | 缺失即记录不可用 |
| `model_code` | string | 否 | `MX-800` | 缺型号时外委判断走保守路径 |
| `dept_code` | string | 是 | `DEPT-ICU` | 缺失即记录不可用 |
| `dept_name` | string | 是 | `重症医学科` | 缺失即记录不可用 |
| `install_site` | string | 否 | `ICU-3床` | 用于 ASSET_HINT 的床号匹配 |
| `warranty_expire_date` | string | 否 | `2026-03-31` | 与当日比较得出 `warranty_expired` |
| `service_contract_no` | string | 否 | `SC-2025-0188` | 与过保共同决定是否外委 |
| `status` | string | 是 | `in_service` / `maintenance` / `scrapped` | `scrapped` 不可绑定 |

**歧义拒绝**：`AssetResolver` 命中 0 台 → 「未匹配到资产」；命中 ≥2 台 → 返回候选（名称 / 科室 / 位置 / 型号）且 `accepted=false`，不自动绑定；唯一命中且记录可用才绑定。

## 3. 工单写回 · `POST {equipment_base_url}/api/v1/repair-orders`

请求头：`Authorization: Bearer $EQUIPMENT_TOKEN`、`Idempotency-Key: sha256(asset_code|reported_at)`、`Content-Type: application/json`。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:--:|---|
| `repair_no` | string | 是 | 单据唯一键 |
| `asset_code` | string | 是 | 与读回同一标识 |
| `dept_code` | string | 是 | 报修科室 |
| `priority` | string | 是 | `p1`-`p4`，来自决策表 |
| `fault_card` | object | 是 | 结构化故障卡（见下） |
| `assigned_engineer` | string | 否 | 医工确认后才写入 |
| `state` | string | 是 | `dispatched`/`accepted`/`in_progress`/`awaiting_parts`/`outsourced`/`pending_verification`/`closed` |
| `disposal_note` | string | 否 | 验收前只是本地草稿，不发送 |
| `closed_at` | string | 否 | **只有科室验收签字后才有值** |

响应：`{ "receipt_no": string, "accepted_state": string }`。非 2xx / 超时 → 建 incident + `pending_writeback`，不静默丢弃。

**幂等键算法**：`sha256(asset_code + "|" + reported_at)`，与线程、时间、重试次数无关；重投复用同一键。

## 4. 故障卡 JSON

```json
{
  "symptom_code": "FDPC-MON-001",
  "symptom_text": "屏幕黑屏无显示",
  "component_candidates": ["CMP-SCREEN"],
  "priority_hint": "p2",
  "outsource_hint": false,
  "evidence_spans": [{"start": 0, "end": 8, "quote": "3床监护仪黑屏", "note": "词表命中"}],
  "confidence": 0.95,
  "reason_category": "DISPLAY",
  "source": "RULE_BASED",
  "gate_result": "ACCEPTED"
}
```

`evidence_spans.start/end/quote` 必须能在 `raw_text` 上精确切片；校验失败的跨度直接丢弃并记原因，不允许编造原文。

## 5. 错误语义总表

| 场景 | 本地状态 | 台账状态 | 用户可见 |
|---|---|---|---|
| 资产多命中 | 不启动实例 | 未写 | 候选清单，要求先选资产 |
| 模型不可达 | 不推进节点 | 未写 | 「模型不可用，已转人工录入」 |
| 映射缺字段 | 不发送请求 | 未写 | `MAPPING_FAILED` incident |
| 外呼失败/超时 | 保持原状态 | 未知 | `pending_writeback` + 「回写未完成」 |
| 验收前 | `pending_verification` | 无 `closed` | 处置结论标「草稿」 |
| 验收签字 | `closed` | `closed` + `closed_at` | 回执号 + 同步状态 `SYNCED` |
