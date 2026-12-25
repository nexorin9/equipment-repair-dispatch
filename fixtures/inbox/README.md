# 报修投递样例（fixtures/inbox/）

> **这些是构造样例，不是院内真实报修记录。** 语料目录 `domain/corpus/` 里没有设备报修原话
> （详见 [`../gold/README.md`](../gold/README.md) 的「已知缺口」），所以本目录只提供
> **构造的**投递文件，用来跑通「原话 → 故障卡 → 优先级 → 依据」这条竖切并做回归。

## 文件清单

| 文件 | 覆盖点 | 编码 |
|---|---|---|
| `2026-11-17-icu-3bed-monitor.txt` | 床旁监护仪黑屏 → p2（monitoring 层级） | UTF-8 |
| `2026-11-17-ed-defib-alarm.txt` | 抢救类设备报警且自检不过 → p1（critical + 报警类现象） | UTF-8 |
| `2026-11-17-us-ultrasound-error.txt` | 检查设备报错 → p3（diagnostic 层级） | UTF-8 |
| `2026-11-17-office-printer.txt` | 辅助办公设备 → p4（auxiliary 层级） | UTF-8 |
| `2026-11-17-lab-fridge-gbk.txt` | **GB18030 编码**的投递文件，验证编码回退 | GBK |

## 格式

```
# 注释行
REPAIR_NO: REQ-7K2M9QD4
ASSET_HINT: ICU 3床 监护仪
REPORTED_AT: 2026-11-17T02:41:00
RAW_TEXT:
3床监护仪黑屏，重启还是黑，电量显示正常但是屏幕没有信号，护士站喊人都喊不应。
```

- `RAW_TEXT:` 之后到文件结束是报修原话；
- 三个头字段都可省（`REPAIR_NO` 省略时由「资产指代 + 原话」派生，同一句原话重复投递得到同一单号）。

## 跑法

```bash
bash scripts/erd.sh intake --input fixtures/inbox
```

产物：`out/fault-card-<repair_no>.json`（逐条故障卡与依据）、`out/dispatch-board.csv`（派工看板）。
