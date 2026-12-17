# 测试数据导出 · JSON Lines v1

在「测试校正 → 记录 → 导出」里确认条数，然后在系统保存窗口选择本机目录。多选时只导出所选记录，其余情况导出当前筛选结果。未筛选时导出全部可读记录。建议保存到不自动同步的位置。

文件是未加密的 UTF-8 文本。三轴运动数据可能反映个人动作，导出副本由你自行管理。删除应用内的记录或卸载应用不会清理副本。仓库默认忽略 `*.jsonl`。

## 如何读取

每一行是一个独立的 JSON 对象。所有行都有 `version: 1`。前面的每行是一条 `type: "trial"` 记录，最后一行是 `{"type":"complete","version":1,"count":N}`，其中 N 是实际导出的记录条数。缺少末行或数量不匹配时应重新导出，避免把中断的文件当成完整数据集。

| 字段 | 含义 |
| --- | --- |
| `sequence` | 本文件内从 1 开始的序号，重导后可能变化 |
| `source` | `manual` 手动实验，`alarm` 监测报警片段 |
| `alarm` | 手动实验为 null。报警片段含当时的灵敏度 `level` 与触发点 `triggerNs`，更改回放区间不会修改原始触发点 |
| `plan` | 未分类时可为 null。含 `action`、`surface`、`heightCm`，高度 0 为未知，−1 为不适用。手动实验还含 `expected`（预期是否报警）和 `seconds`（时长上限） |
| `outcome` | 用户确认的实况。DROP 为掉落，NO_DROP 为未掉落，UNKNOWN 为未标注，INVALID 为无效 |
| `samples` | 完整片段的传感器数据，原始投递顺序。每项是 `[传感器, 相对纳秒, x, y, z]`。accel 含重力，单位 m/s²，gyro 单位 rad/s。缺少陀螺仪时不补值 |
| `fromNs`、`toNs` | 已应用的回放闭区间，和 samples、触发点共用同一个片段相对时间轴。切换选区不会裁剪 samples |
| `metrics` | 选区指标，包括 `usable`、两路采样率 Hz、加速度最小与最大值 g、角速度峰值 rad/s、最长低加速度时长 ns、最大失重积分 ms 和加速度断档数 |
| `replay` | 按当前版本回放得出的三档首次触发。CONSERVATIVE、BALANCED、SENSITIVE 未触发时各自为 null |

预设动作和环境保留可读名称。未分类值为 null，自定义文字替换为本文件内的随机数字代号。同一字段内相同的值共用代号，跨文件不能按代号合并。要研究放入口袋、上下挥舞或小臂放下，可选用对应预设。导出排除设备信息、钟表时间、配置名称和本机记录编号。

每个回放命中对象包含 `startNs`、`supportNs`、`triggerNs`（候选开始、首次恢复承托和最终判定时刻），`lowDurationNs`、`deepDurationNs`（低加速度段跨度和其中最长连续近失重时长），`deficitMs`、`requiredMs`（实际失重积分和当时的门槛），以及 `rotated`、`impact`、`settled`（旋转、明显减速和趋稳标记）。

**v0.3.1 沿用 JSON Lines v1。** 在同一档的非空 `replay` 对象内，`triggerNs - supportNs > 220_000_000`（超过 220 ms）表示这次回放实际用到了延长时间。不要混用原始报警的 `alarm.triggerNs`。较早触发也可能发生过回弹。

常规复核从 `supportNs` 起最多 220 ms。仅当该候选连续近失重至少 100 ms（保守档 ≤0.20 g，其余 ≤0.24 g），从承托首样起出现 ≥1.8 g，随后在原窗口内降到不足 0.80 g，复核上限才延至 280 ms。重复回弹不顺延，原有判据满足即触发。

## 用 Python 核对导出并找出实测误报

以下示例只读取本地文件。先确认完成标记，再筛选实际报警且用户明确标为未掉落的片段。区分原始报警与新版回放，避免误把未标注样本当作未掉落。

```python
import json
from pathlib import Path

path = Path("PhoneDropWarning.jsonl")
count = 0
complete = False
with path.open(encoding="utf-8") as f:
    for line in f:
        row = json.loads(line)
        if complete or row.get("version") != 1:
            raise ValueError("文件版本或行顺序有误")
        if row["type"] == "complete":
            if row["count"] != count:
                raise ValueError("记录数不匹配")
            complete = True
        elif row["type"] == "trial" and row["sequence"] == count + 1:
            count += 1
        else:
            raise ValueError("记录顺序有误")
if not complete:
    raise ValueError("文件未写完")

with path.open(encoding="utf-8") as f:
    for line in f:
        r = json.loads(line)
        if r["type"] == "trial" and r["source"] == "alarm" and r["outcome"] == "NO_DROP":
            level = r["alarm"]["level"]
            print(r["sequence"], (r["plan"] or {}).get("action"), level,
                  r["alarm"]["triggerNs"], r["replay"][level])
```

报警片段只覆盖已经触发的情况，不能单靠这些片段估算漏报率或每小时误报率。评估漏报仍需要包含未触发样本的手动实验。重放时保持样本投递顺序，两路之间的相对时间可能并不严格递增。
