-- 医疗设备报修调度系统 · 本地工作态 schema（v1）
-- 权威数据源始终是院内资产台账；本库只承载工作态、审计与待补写队列。
-- 本脚本幂等可重放：全部 CREATE 使用 IF NOT EXISTS；列结构不兼容由 Migrator 显式报错。

CREATE TABLE IF NOT EXISTS schema_version (
  version TEXT PRIMARY KEY,
  applied_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS repair_orders (
  repair_no TEXT PRIMARY KEY,
  reported_at TEXT,
  source_file TEXT,
  asset_hint TEXT,
  asset_code TEXT,
  dept_code TEXT,
  dept_name TEXT,
  device_code TEXT,
  device_name TEXT,
  tier TEXT,
  symptom_code TEXT,
  symptom_text TEXT,
  priority TEXT,
  state TEXT NOT NULL,
  assigned_engineer TEXT,
  disposal_note TEXT,
  closed_at TEXT,
  sync_state TEXT DEFAULT 'LOCAL',
  receipt_no TEXT,
  accepted_state TEXT,
  fault_card_json TEXT,
  basis_doc_no TEXT,
  basis_clause_ref TEXT,
  spec_version TEXT,
  pending_reason TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS process_instances (
  process_instance_id TEXT PRIMARY KEY,
  process_definition_key TEXT NOT NULL,
  business_key TEXT NOT NULL UNIQUE,
  spec_version TEXT NOT NULL,
  state TEXT NOT NULL,
  suspended INTEGER NOT NULL DEFAULT 0,
  duplicate_starts INTEGER NOT NULL DEFAULT 0,
  variables_json TEXT NOT NULL DEFAULT '{}',
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_instances (
  activity_instance_id TEXT PRIMARY KEY,
  process_instance_id TEXT NOT NULL,
  parent_activity_instance_id TEXT,
  node_key TEXT NOT NULL,
  node_name TEXT,
  node_state TEXT NOT NULL,
  waiting_user TEXT,
  waiting_since TEXT,
  closed_at TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS incidents (
  incident_id TEXT PRIMARY KEY,
  repair_no TEXT NOT NULL,
  node_key TEXT NOT NULL,
  type TEXT NOT NULL,
  state TEXT NOT NULL,
  reason TEXT NOT NULL,
  annotation TEXT,
  operator TEXT,
  created_at TEXT NOT NULL,
  resolved_at TEXT
);

CREATE TABLE IF NOT EXISTS node_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  repair_no TEXT NOT NULL,
  node TEXT NOT NULL,
  actor TEXT,
  action TEXT NOT NULL,
  detail TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS outbound_calls (
  call_id TEXT PRIMARY KEY,
  repair_no TEXT,
  endpoint TEXT NOT NULL,
  method TEXT NOT NULL,
  idempotency_key TEXT,
  request_summary TEXT,
  status_code INTEGER,
  latency_ms INTEGER,
  attempts INTEGER NOT NULL,
  result TEXT NOT NULL,
  reason TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS model_calls (
  request_id TEXT PRIMARY KEY,
  repair_no TEXT,
  provider TEXT NOT NULL,
  model TEXT NOT NULL,
  prompt_version TEXT NOT NULL,
  params_summary TEXT,
  latency_ms INTEGER,
  input_tokens INTEGER,
  output_tokens INTEGER,
  input_hash TEXT NOT NULL,
  output_hash TEXT,
  validation_result TEXT,
  degraded INTEGER NOT NULL DEFAULT 0,
  error_kind TEXT,
  attempts INTEGER NOT NULL DEFAULT 1,
  debug_excerpt TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS pending_writeback (
  queue_id TEXT PRIMARY KEY,
  repair_no TEXT NOT NULL,
  endpoint TEXT NOT NULL,
  method TEXT NOT NULL,
  request_json TEXT NOT NULL,
  idempotency_key TEXT NOT NULL,
  failure_reason TEXT NOT NULL,
  attempts INTEGER NOT NULL,
  next_retry_at TEXT NOT NULL,
  state TEXT NOT NULL,
  created_at TEXT NOT NULL,
  resolved_at TEXT
);

CREATE TABLE IF NOT EXISTS decision_snapshots (
  snapshot_id TEXT PRIMARY KEY,
  repair_no TEXT NOT NULL,
  decision_key TEXT NOT NULL,
  inputs_json TEXT NOT NULL,
  chain_json TEXT NOT NULL,
  result_json TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS spec_versions (
  version TEXT PRIMARY KEY,
  effective_from TEXT,
  effective_to TEXT,
  node_count INTEGER NOT NULL,
  status TEXT NOT NULL,
  detail TEXT,
  registered_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS job_runs (
  run_id TEXT PRIMARY KEY,
  job_key TEXT NOT NULL,
  repair_no TEXT,
  period TEXT NOT NULL,
  status TEXT NOT NULL,
  detail TEXT,
  created_at TEXT NOT NULL,
  UNIQUE(job_key, repair_no, period)
);

CREATE INDEX IF NOT EXISTS idx_node_events_repair ON node_events(repair_no);
CREATE INDEX IF NOT EXISTS idx_node_events_time ON node_events(created_at);
CREATE INDEX IF NOT EXISTS idx_incidents_repair ON incidents(repair_no);
CREATE INDEX IF NOT EXISTS idx_incidents_state ON incidents(state);
CREATE INDEX IF NOT EXISTS idx_activity_instance_pid ON activity_instances(process_instance_id);
CREATE INDEX IF NOT EXISTS idx_outbound_repair ON outbound_calls(repair_no);
CREATE INDEX IF NOT EXISTS idx_model_repair ON model_calls(repair_no);
CREATE INDEX IF NOT EXISTS idx_pending_state ON pending_writeback(state);
CREATE INDEX IF NOT EXISTS idx_job_runs_period ON job_runs(job_key, period);
