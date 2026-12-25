# 架构与数据流说明

## 总览

```
报修原话（inbox/ 或桌面录入）
   → IntakeService / ExtractPipeline → FaultCard（证据跨度可定位）
   → DecisionTable（priority / outsource / escalate，命中链可解释）
   → FlowRuntime（businessKey = repair_no） + StateGuard（7 态迁移）
   → EquipmentLedgerClient（字段映射 + 幂等键 + 退避重试） → pending_writeback（失败去向）
   → LedgerWriteService.signoff（仅 待验收 → 已关闭 回写 closed）
   → AuditExportService（node_events + outbound_calls + model_calls → 时间线 CSV）
```

## 关键不变量

1. 本地 SQLite 是**工作态**，资产台账是**权威源**；冲突以台账为准，本地人工备注保留。
2. 同一 `repair_no` 重复启动只产生一个流程实例；同一幂等键只产生一条待补写记录。
3. `closed` 只能由科室验收签字触发；其它路径写本地草稿，不回写台账。
4. 模型输出不是结论：表外值丢弃、证据跨度无法定位则丢弃、低置信强制人工。
5. 状态迁移先判后改；非法迁移创建 incident 且状态保持原值。
6. HTTP 客户端全项目只有一个出口；测试替身只在 `src/test/`。

## 桌面与命令行的边界

桌面 UI 只通过 `ui/DesktopModel` 访问工作态库与服务；面板不直接写状态、不拼业务规则。
命令行入口 `Main` 与桌面入口 `DesktopApp` 共用同一批服务类，产物目录与数据库路径一致。
