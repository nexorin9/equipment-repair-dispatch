# RUNBOOK · 医疗设备报修调度系统（命令行）

> 本文件是本工具的**唯一入口说明**：命令、参数、默认值、输入样例、产物路径、字段核对方式，以及一次真实运行的完整回显。
> 产品说明（适用场景 / 能力要点 / 架构）见 [`../README.md`](../README.md)；判定规则与依据见 [`../config/rules.yaml`](../config/rules.yaml)。

---

## 0. 三条命令

| 命令 | 作用 | 典型触发 |
|---|---|---|
| `bash scripts/erd.sh basis` | 读院内真实语料 → 逐条判定规范义务 → 落规范义务索引 | 规则表或语料更新后重建索引 |
| `bash scripts/erd.sh intake` | 读报修原话 → 故障卡 + 优先级 + 依据 → 落故障卡与派工看板 | 医工贴入一句报修原话 |
| `bash scripts/erd.sh doctor` | 自检：配置 / 规则表 / 词表 / 语料 / 产物目录与工作态库 | 装机后、换环境后 |

命令可在任意目录执行：`scripts/erd.sh` 按自身位置解析项目根（`-Derd.home`），不依赖当前工作目录。

---

## 1. 构建与依赖

| 项 | 要求 | 说明 |
|---|---|---|
| JDK | 17 及以上 | 代码用 `java.net.http.HttpClient`、`record`、文本块；`maven.compiler.release=17` |
| Maven | 3.9 及以上 | 仓内带 `mvnw`；离线环境用 `mvn -o` |
| 打包产物 | `target/equipment-repair-dispatch.jar` | shade 打成单一可执行 jar（含 sqlite-jdbc、snakeyaml） |

```bash
cd equipment-repair-dispatch
mvn -q -DskipTests package        # 产出 target/equipment-repair-dispatch.jar
mvn -q test                       # 14 条测试（含 73 例金标准对拍）
```

`scripts/erd.sh` 会依次找 `JAVA_HOME`、本机 Homebrew JDK（`/opt/homebrew/opt/openjdk@17`）、系统 `java`；找不到 jar 时打印构建命令并以退出码 `4` 退出。

---

## 2. 参数与默认值

### 2.1 命令行参数

| 参数 | 适用命令 | 默认值 | 说明 |
|---|---|---|---|
| `--input <文件或目录>` | `intake` | `<项目根>/inbox` | 报修投递文件（`.txt`）或装了投递文件的目录；目录下的 `.txt` 按文件名排序处理 |
| `--out <目录>` | `basis` / `intake` | `<项目根>/out` | 产物目录，不存在时自动创建 |

### 2.2 环境变量（凭据一律从环境变量读，代码内无任何真实地址与令牌）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `EQUIPMENT_BASE_URL` | 未配置 | 院内资产台账根地址。未配置时 `intake` **显式标注「资产未校验」**，不会把词表识别当成「已核对」 |
| `EQUIPMENT_TOKEN` | 未配置 | 台账 Bearer 令牌（`Authorization: Bearer $EQUIPMENT_TOKEN`） |
| `WECOM_WEBHOOK_URL` | 未配置 | 企业微信机器人 webhook（催办 / 升级通知）；本轮未接入，留作后续作业 |
| `MODEL_BASE_URL` / `MODEL_API_KEY` / `MODEL_NAME` / `MODEL_TIMEOUT_MS` | 未配置 | OpenAI-compatible 模型服务。本轮判定内核**不依赖模型**，故障卡置信度为规则派生（产物里写明来源） |
| `CORPUS_DIR` | 自动向上找 `domain/corpus` | 院内语料目录（每份语料带同名 `.meta.json`，文号取自 `doc_no`） |
| `WORK_DB` | `<项目根>/data/equipment-repair.db` | 本地工作态 SQLite（权威数据源始终是资产台账） |
| `OUT_DIR` | `<项目根>/out` | 产物目录 |
| `RULES_FILE` | `<项目根>/config/rules.yaml` | 判定规则表（唯一规则真源） |
| `DICT_DIR` | `<项目根>/dictionaries` | 设备 / 现象 / 部件词表 |

`.env.example` 只给键名，不含任何凭据；程序**不自动加载** `.env`，需自行 `set -a && . ./.env && set +a`。

---

## 3. 输入样例

### 3.1 报修投递文件（`inbox/` 或 `fixtures/inbox/`）

```
# 报修投递样例
REPAIR_NO: REQ-7K2M9QD4
ASSET_HINT: ICU 3床 监护仪
REPORTED_AT: 2026-11-17T02:41:00
RAW_TEXT:
3床监护仪黑屏，重启还是黑，电量显示正常但是屏幕没有信号，护士站喊人都喊不应。
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `REPAIR_NO` | 否 | 省略时由「资产指代 + 原话」派生（`REQ-` + 8 位大写字母数字），**同一句原话重复投递得到同一单号**，这是幂等的前提 |
| `ASSET_HINT` | 否 | 资产指代（床号 + 设备类别，或台账编码）。台账可达时按此匹配 `asset_code` / `install_site` / `asset_name` |
| `REPORTED_AT` | 否 | 报修时间，缺省取运行时刻；参与幂等键计算 |
| `RAW_TEXT:` | 是 | 其后到文件结束为报修原话；支持错别字、方言、科室简称 |

文件编码：UTF-8 优先，失败自动回退 GB18030（院内系统导出常见 GBK；样例 `fixtures/inbox/2026-11-17-lab-fridge-gbk.txt` 即为 GBK 文件）。

### 3.2 院内语料（`domain/corpus/`）

```
domain/corpus/<类别>/<文件名>.txt        # 正文（UTF-8 或 GB18030）
domain/corpus/<类别>/<文件名>.meta.json  # 文号 doc_no、标题、发文机关、来源地址、抓取时间
```

读取策略：`.txt` 优先 → 若 `.txt` 含替换字符（抓取期编码丢失）→ 回退同名 `.html` 原件并标 `degraded=true` → 纯 PDF/docx 无正文则跳过并计入统计，不假装读到。

---

## 4. 产物路径与字段核对

### 4.1 `basis` → 规范义务索引

| 产物 | 内容 |
|---|---|
| `out/basis-index.json` | 全量条款判定：文号、语料文件、条款号、条款正文、义务类型、适用范畴、是否承接工单、时限、是否要签字、判定理由 |
| `out/basis-index.csv` | 同样字段的表格版（逗号分隔，含 `reason` 列） |
| `data/equipment-repair.db` → `basis_index` 表 | 同一批判定结果落本地工作态（幂等 upsert，键 = 文号 + 语料文件 + 条款号） |

字段核对（CSV 列序固定）：

| 列 | 含义 | 怎么核对 |
|---|---|---|
| `doc_no` | 文号 | 与 `domain/corpus/<类别>/<文件名>.meta.json` 的 `doc_no` 一致 |
| `source_file` | 语料文件 | 相对仓库根的路径，文件真实存在 |
| `clause_ref` | 条款号 | 如「七、急危重患者抢救制度·2」「第七条」 |
| `duty` | 义务类型 | `none`（判不出）/ `unspecified`（有义务但未归类）/ `record` / `check` / `signoff` / `ensure_available` / `allocate` / `report` / `approve` |
| `scope` | 适用范畴 | `equipment` / `hospital` / `records` / `clinical` / `insurance` / `pharmacy` / `none` |
| `applies_to_repair_order` | 是否落到设备维保工单 | `yes`（直接承接）/ `manual`（需人工确认）/ `no`（不承接） |
| `deadline_minutes` | 条款自带时限 | 分钟数；无则空 |
| `signoff_required` | 是否要求签字确认 | `true` / `false` |
| `reason` | 判定理由 | 命中哪条规则、为何这样判 |

### 4.2 `intake` → 故障卡与派工看板

| 产物 | 内容 |
|---|---|
| `out/fault-card-<repair_no>.json` | 单条报修的完整判定：资产解析、故障卡、优先级与依据、合规检查项、幂等键、状态、下一步 |
| `out/dispatch-board.csv` | 全部报修的派工看板（一行一单） |
| `data/equipment-repair.db` → `repair_orders` / `node_events` | 工单与节点事件（幂等 upsert + 追加写） |

故障卡关键字段：

| 字段 | 含义 | 怎么核对 |
|---|---|---|
| `fault_card.symptom_code` / `symptom_text` | 命中的故障现象 | 与 `dictionaries/symptom-terms.csv` 对得上 |
| `fault_card.component_candidates[].component_code` | 部件候选 | 与 `dictionaries/component-terms.csv` 对得上；`source` 恒为「词表命中」 |
| `fault_card.evidence_spans[]` | 证据句位置 | `start`/`end` 是 `raw_text` 的字符下标，`quote` 必须能在 `raw_text` 里原样找到 |
| `fault_card.confidence` / `confidence_source` | 置信度与其来源 | 本轮为规则派生（词表命中计数），**不是**模型输出 |
| `priority.level` | p1–p4 | 与 `config/rules.yaml` 的 `priority_rules` 对得上 |
| `priority.basis.doc_no` / `clause_ref` / `quote` | 优先级依据 | 文号 + 条款号 + 原文引用，可在 `domain/corpus` 逐字核对 |
| `priority.sla_minutes` / `sla_source` | 响应时限及其来源 | 来源恒标「本院默认配置（非文件规定）」，不冒充文件规定 |
| `compliance_checks[]` | 本单须满足的规范义务 | 来自 `basis_index` 中 `applies=yes` 的条款 |
| `manual_confirmations[]` | 需人工确认的条款 | 来自 `applies=manual` 的条款 |
| `idempotency_key` | 幂等键 | `sha256(asset_code\|reported_at)` |
| `asset_resolution.status` | 资产解析状态 | `resolved_from_ledger` / `ambiguous` / `not_found` / `ledger_unavailable`；**歧义不猜**，多命中时返回候选清单，选定前不启动工单 |

派工看板列：`repair_no, reported_at, device_code, device_name, tier, symptom_code, symptom_text, priority, sla_minutes, state, evidence_quote, basis_doc_no, basis_clause_ref`。

---

## 5. 故障排查（`doctor` 输出即排查清单）

| 现象 | 原因 | 处理 |
|---|---|---|
| `[配置缺失] 缺少必填配置 …` | 环境变量没设 | 按提示设对应变量；`.env` 需 `set -a && . ./.env && set +a` 后再执行 |
| `找不到语料目录` | 不在仓库 round 目录且未设 `CORPUS_DIR` | `export CORPUS_DIR=<仓库根>/domain/corpus` |
| `找不到规则表 config/rules.yaml` | 未在项目根执行 | 用 `bash scripts/erd.sh …`（脚本自带项目根定位），或设 `RULES_FILE` |
| `找不到 target/equipment-repair-dispatch.jar` | 未构建 | `cd equipment-repair-dispatch && mvn -q -DskipTests package` |
| 资产解析为 `ledger_unavailable` | 台账不可达或未配置 | 查 `EQUIPMENT_BASE_URL` / `EQUIPMENT_TOKEN`；在此状态下资产**未校验**，不得当作已核对 |
| 设备识别为「未识别」 | 原话没有设备类别词 | 医工补 `ASSET_HINT`；或按院内口径扩充 `dictionaries/device-categories.csv` |
| 现象未命中 | 词表未覆盖该说法 | 扩充 `dictionaries/symptom-terms.csv`（本轮词表为本轮自建初版，见 `dictionaries/README.md`） |

---

## 6. 真实运行（可复制重跑）

命令（在本 round 根目录执行）：

```bash
bash equipment-repair-dispatch/scripts/erd.sh basis
bash equipment-repair-dispatch/scripts/erd.sh intake --input equipment-repair-dispatch/fixtures/inbox
```

完整回显（2026-11-17 实跑，未改写）：

```
=== 规范义务索引 ===
语料目录：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/domain/corpus
语料份数：32（其中降级读取 2 份）
切出条款：1263
判定为设备维保直接承接（applies=yes）：47 条
判定为需人工确认或不承接：1216 条
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/basis-index.json
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/basis-index.csv
工作态库：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/data/equipment-repair.db
--- 前 5 条判定示例 ---
[医保发〔2024〕33号 一、做好新版药品目录落地执行工作] duty=none scope=none applies=no :: 一、做好新版药品目录落地执行工作
[医保发〔2024〕33号 一、做好新版药品目录落地执行工作·（一）] duty=record scope=pharmacy applies=no :: （一）及时切换新版药品目录。 《2024年药品目录》自2025年1月1日起正式执行，《国家基本医疗保险、工伤保险和生育保…
[医保发〔2024〕33号 一、做好新版药品目录落地执行工作·（二）] duty=record scope=pharmacy applies=no :: （二）规范药品医保支付标准管理。 协议期内谈判药品（以下简称谈判药品）和竞价药品执行全国统一的医保支付标准。谈判药品的支…
[医保发〔2024〕33号 二、切实提升药品供应保障水平] duty=none scope=none applies=no :: 二、切实提升药品供应保障水平
[医保发〔2024〕33号 二、切实提升药品供应保障水平·（一）] duty=unspecified scope=pharmacy applies=no :: （一）做好新增药品挂网工作。 各省（自治区、直辖市）医保局要指导相关药品企业于2024年12月底前完成目录新增药品在省级…
=== 报修判定 ===
输入：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/fixtures/inbox（5 条报修）
--- REQ-4T8N2RBW ---
原话：急诊抢救室那台除颤仪一直报警，自检过不了，屏幕报错误码，主机电源灯是灭的。
设备：除颤仪（critical）
现象：设备持续报警提示故障码 置信度：0.95（规则派生（词表命中计数，非模型输出））
优先级：p1（P1 抢救与生命支持设备不可用）
依据：国卫医发〔2018〕8号 七、急危重患者抢救制度·2 :: 医疗机构应当建立抢救资源配置与紧急调配的机制，确保各单元抢救设备和药品可用。
合规检查项：5 条直接承接 / 41 条待人工确认
资产解析：ledger_unavailable —— 未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中
状态：dispatched；下一步：台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/fault-card-REQ-4T8N2RBW.json
--- REQ-7K2M9QD4 ---
原话：3床监护仪黑屏，重启还是黑，电量显示正常但是屏幕没有信号，护士站喊人都喊不应。
设备：监护仪（monitoring）
现象：屏幕黑屏无显示 置信度：0.95（规则派生（词表命中计数，非模型输出））
优先级：p2（P2 监护与检测设备故障，影响床旁监测）
依据：国卫医发〔2018〕8号 十、查对制度·1 :: 医疗机构的查对制度应当涵盖患者身份识别、临床诊疗行为、设备设施运行和医疗环境安全…
合规检查项：5 条直接承接 / 41 条待人工确认
资产解析：ledger_unavailable —— 未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中
状态：dispatched；下一步：台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/fault-card-REQ-7K2M9QD4.json
--- REQ-2H8V6CYM ---
原话：检验科那台药品冷藏箱不制冷了，温度显示往上走，里面的试剂要报废，麻烦快点。
设备：药品冷藏箱（general）
现象：制冷设备不制冷温度不降 置信度：0.8（规则派生（词表命中计数，非模型输出））
优先级：p3（P3 一般诊疗设备故障，尚不影响抢救与床旁监测）
依据：国卫医发〔2018〕8号 十、查对制度·1 :: 医疗机构的查对制度应当涵盖患者身份识别、临床诊疗行为、设备设施运行和医疗环境安全…
合规检查项：5 条直接承接 / 41 条待人工确认
资产解析：ledger_unavailable —— 未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中
状态：dispatched；下一步：台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/fault-card-REQ-2H8V6CYM.json
--- REQ-9Q3W7FHD ---
原话：行政楼三楼那台打印机无法打印，队列里的文件都卡住了，其它科室打单子也受影响。
设备：打印机（auxiliary）
现象：打印失败无输出 置信度：0.8（规则派生（词表命中计数，非模型输出））
优先级：p4（P4 辅助与办公类设备故障）
依据：国卫医发〔2018〕8号 十、查对制度·1 :: 医疗机构的查对制度应当涵盖患者身份识别、临床诊疗行为、设备设施运行和医疗环境安全…
合规检查项：5 条直接承接 / 41 条待人工确认
资产解析：ledger_unavailable —— 未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中
状态：dispatched；下一步：台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/fault-card-REQ-9Q3W7FHD.json
--- REQ-6J5X3PLQ ---
原话：门诊二楼B超机开机就报错码，探头连接正常，就是打不出图像，病人等着做检查。
设备：超声机（diagnostic）
现象：屏幕报错显示故障代码 置信度：0.95（规则派生（词表命中计数，非模型输出））
优先级：p3（P3 一般诊疗设备故障，尚不影响抢救与床旁监测）
依据：国卫医发〔2018〕8号 十、查对制度·1 :: 医疗机构的查对制度应当涵盖患者身份识别、临床诊疗行为、设备设施运行和医疗环境安全…
合规检查项：5 条直接承接 / 41 条待人工确认
资产解析：ledger_unavailable —— 未配置 EQUIPMENT_BASE_URL：资产未校验（不是「已核对」）；设备类别来自词表命中
状态：dispatched；下一步：台账不可达：资产未校验，派单后须人工复核资产编码；不得视为已核对
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/fault-card-REQ-6J5X3PLQ.json
产物：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/out/dispatch-board.csv
工作态库：/Users/kamini/Desktop/RUN/Agent-GIT-CLAUDE-gpt/projects/round_090_20261111_011454/equipment-repair-dispatch/data/equipment-repair.db {repair_orders=5, node_events=5, basis_index=930}
```

回显里两处口径说明：
- `资产解析：ledger_unavailable` 是**真实状态**——本机没有院内台账端点，工具按设计显式标注「资产未校验」，不把词表识别冒充成台账核对；接上台账后该字段会变成 `resolved_from_ledger`（唯一命中）或 `ambiguous`（多命中，拒绝并给候选）。
- `sla_minutes`（30 / 120 / 480 / 1440）是**本院默认配置**，不是文件规定；文件依据只有「抢救设备可用」「查对制度涵盖设备设施运行」两条，产物里以 `sla_source` 标出。

---

## 7. 本轮未做的事（避免误读）

| 项 | 状态 | 说明 |
|---|---|---|
| 模型抽取（`ModelGateway`） | 未接入 | 本轮故障卡走词表命中，置信度来源写明「规则派生」。接入后字段结构不变，`source` 改为「模型建议（待确认）」 |
| 工单回写资产台账（`POST /api/v1/repair-orders`） | 未实现 | 本轮只做「读」侧的资产核对；回写待后续任务，`Idempotency-Key` 口径已定（`sha256(asset_code\|reported_at)`） |
| 企业微信催办 / 升级作业 | 未实现 | `WECOM_WEBHOOK_URL` 配置位已留 |
| 金标准覆盖范围 | 部分 | 见 [`../fixtures/gold/README.md`](../fixtures/gold/README.md)：规范义务判定内核有 73 例真实条款金标准；**报修原话抽取尚无院内真实语料**，暂用构造样例，缺口已在该文件登记 |
