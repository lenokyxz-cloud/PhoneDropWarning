# 测试数据导出 · JSON Lines v1

在「测试校正 → 记录 → 导出」里确认条数，然后在系统保存窗口选择本机目录。多选时只导出所选记录，其余情况导出当前筛选结果。未筛选时导出全部可读记录。建议保存到不自动同步的位置。

文件是未加密的 UTF-8 文本。三轴运动数据可能反映个人动作，导出副本由你自行管理。删除应用内的记录或卸载应用不会清理副本。仓库默认忽略 `*.jsonl`。

## 如何读取

每一行是一个独立的 JSON 对象。所有行都有 `version: 1`。前面的每行是一条 `type: "trial"` 记录，最后一行是 `{"type":"complete","version":1,"count":N}`，其中 N 是实际导出的记录条数。缺少末行或数量不匹配时应重新导出，避免把中断的文件当成完整数据集。

**开发版 v0.3.5 沿用 JSON Lines v1。** 后台停响未改变导出字段。文件不含自测结果、通知权限、全屏授权状态或按键操作。读取早期导出时，录制版本、回放版本、挥舞过滤依据和近失重占比可能缺失，缺失表示未知。`version` 只标识导出格式。

| 字段 | 含义 |
| --- | --- |
| `sequence` | 本文件内从 1 开始的序号，重导后可能变化 |
| `recordedVersion` | 录制时的应用版本。旧记录为 null，补标或更改区间不会改写录制版本 |
| `replayVersion` | 导出时用于重算结果的应用版本。本版为 `{"name":"0.3.5","code":8}`，两个版本对象均使用 `BuildConfig.VERSION_NAME` 和整数 `BuildConfig.VERSION_CODE` |
| `source` | `manual` 手动实验，`alarm` 监测报警片段 |
| `alarm` | 手动实验为 null。报警片段含当时的灵敏度 `level` 与触发点 `triggerNs`，更改回放区间不会修改原始触发点 |
| `plan` | 未分类时可为 null。含 `action`、`surface`、`heightCm`，高度 0 为未知，−1 为不适用。手动实验还含 `expected`（预期是否报警）和 `seconds`（时长上限） |
| `outcome` | 用户确认的实况。DROP 为掉落，NO_DROP 为未掉落，UNKNOWN 为未标注，INVALID 为无效 |
| `samples` | 完整片段的传感器数据，原始投递顺序。每项是 `[传感器, 相对纳秒, x, y, z]`。accel 含重力，单位 m/s²，gyro 单位 rad/s。缺少陀螺仪时不补值 |
| `fromNs`、`toNs` | 已应用的回放闭区间，和 samples、触发点共用同一个片段相对时间轴。切换选区不会裁剪 samples |
| `metrics` | 选区指标，包括 `usable`、两路采样率 Hz、加速度最小与最大值 g、角速度峰值 rad/s、最长低加速度时长 ns、最大失重积分 ms 和加速度断档数 |
| `replay` | 按当前版本回放得出的三档首次触发。CONSERVATIVE、BALANCED、SENSITIVE 未触发时各自为 null |
| `filteredSwing` | 同样按三档给出本次回放首次触发前第一个因挥舞规则被过滤的候选。没有则为 null，灵敏档恒为 null。未触发时覆盖整个选区 |

内置动作和环境保留名称，即使从动作库移除了该预设。旧记录中的「上下挥舞」仍按原名导出，不会自动改为「自由挥舞」。未分类为 null。自定义标签即使已加入动作库，也换成本文件内的随机数字代号。同一字段下相同的文字共用代号，跨文件不能按代号合并。文件不含动作库清单、设备信息、钟表时间、配置名称或本机记录编号。

### 如何区分触发与挥舞过滤

`replay` 和 `filteredSwing` 的非空对象都含 `startNs`（候选开始）、`supportNs`（首次恢复承托）、`lowDurationNs`（首末低加速度样本的时间差）、`deepDurationNs`（其中最长连续近失重时长）、`deepRatio`（后者除以前者，范围 0～1）和 `rotated`（旋转标记）。

均衡、保守档在原有低加速度和近失重时长要求满足后，若低加速度段内角速度达到 2.5 rad/s 且 `deepRatio < 0.5`，则在 `supportNs` 当场过滤。恰好一半可继续复核。过滤发生在确认落地之前，不能据此认定一定避免了一次误报。同档后续仍可触发，所以两个对象可以同时有值。

只有 `replay` 的命中对象另含 `triggerNs`（实际判定时刻）、`deficitMs`、`requiredMs`（失重积分和当时门槛）以及 `impact`、`settled`（明显减速和趋稳标记）。

在同一档的非空 `replay` 对象内，`triggerNs - supportNs > 220_000_000`（超过 220 ms）表示这次回放实际用到了延长时间。不要混用原始报警的 `alarm.triggerNs`。较早触发也可能发生过回弹。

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
                  r.get("recordedVersion"), r.get("replayVersion"),
                  r["alarm"]["triggerNs"], r["replay"][level],
                  r.get("filteredSwing", {}).get(level))
```

报警片段只覆盖已经触发的情况，不能单靠这些片段估算漏报率或每小时误报率。评估漏报仍需要包含未触发样本的手动实验。重放时保持样本投递顺序，两路之间的相对时间可能并不严格递增。
