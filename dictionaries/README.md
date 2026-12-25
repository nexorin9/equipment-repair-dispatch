# 词表（dictionaries/）

> 三个词表都是**本轮自建初版**，用于把一句报修原话落到「设备类别 / 故障现象 / 部件候选」。
> 它们**不是**外部权威字典，因此在下表里逐项标注了来源与后续替换计划——不冒充权威数据。

| 文件 | 内容 | 来源 | 规模 | 后续替换计划 |
|---|---|---|---|---|
| `device-categories.csv` | 设备类别 → 临床口语别名 + 层级（critical / monitoring / diagnostic / general / auxiliary） | **本轮自建**（依据院内常见设备品类与临床口语） | 22 类 | 接公开器械目录（如 FDA MAUDE 的 `problem` 表 + 院内资产台账 `asset_name` 去重）后合并；层级映射须由医学装备科确认 |
| `symptom-terms.csv` | 故障现象词 → 现象码 + 标准描述 + 严重度提示 | **本轮自建**（依据设备故障的一般表述） | 20 条 | 同上：用公开器械问题码做枚举目标，替换本表的自造码 |
| `component-terms.csv` | 部件候选词 → 部件码 + 分类 | **本轮自建** | 15 条 | 同上 |

## 口径说明

- 词表命中一律标 `source = 词表命中`，与将来接入的模型建议（`模型建议（待确认）`）区分开；
- 命中顺序按**别名长度**优先（长别名更具体），同一台设备只出一次候选；
- 词表**只用于抽取候选**，不用于下结论：故障卡仍须医工确认，置信度是规则派生的计数，不是模型置信度；
- 词表扩充只改这三个 CSV，不动代码。

## 格式

```
# device-categories.csv：code,name,tier,aliases（别名用 | 分隔）
DEV-MONITOR,监护仪,monitoring,监护仪|心电监护|监护仪报警主机

# symptom-terms.csv：code,term,text,severity_hint
SCR-BLACKSCREEN,黑屏,屏幕黑屏无显示,p2

# component-terms.csv：code,name,category,aliases
CMP-SCREEN,显示屏组件,显示,屏幕|显示屏
```
