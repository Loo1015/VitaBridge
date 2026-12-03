# openGym 训练备注

此目录处理 openGym 写入 Health Connect 的训练备注。入口按备注的 Android 来源包名分流，运动记录合并时保留备注来源。新增训练来源可在 `workout/notes` 下建自己的目录，把来源规则、解析器和上游依据放在一起。

## 上游 1.4.5

- `ExerciseSessionRecord.notes` 来自「复制为文本」。动作包含名称行、用逗号加空格分隔的组数据行，以及可选备注。普通动作按空行分块。超级组共享同一块，块首是本地化标题。 [文本生成器](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/frontend/src/lib/workout-text.js) · [上游样例测试](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/frontend/src/lib/workout-text.test.js#L27-L46)
- Health Connect 导出会去掉含重量单位的训练摘要，备注最长 1,000 个 UTF-16 代码单元。截断标记是 `…`。分段只提供标准动作类型和组数据（如次数、时间），无法恢复动作原名及每段重量。 [Health Connect 导出器](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/frontend/src/lib/health-connect.js#L120-L159) · [分段生成器](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/frontend/src/lib/health-segments.js)
- 原始训练 JSON 的结构是 `Workout.entries[].sets[]`，有重量、次数和 RIR/RPE 等字段。递减段和休息暂停的细节见组模型。 [OpenAPI](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/api/openapi.yaml#L6677-L6723) · [组模型](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/docs/dev/SET_TYPES.md)
- `workout.finished` Webhook 有独立的 v1 JSON 规范。1.4.5 的组映射包含重量、次数、RIR/RPE 和分侧等字段。递减段 `drops` 保存在原始训练 JSON 里。 [Webhook 规范](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/docs/INTEGRATIONS.md#what-gets-sent) · [组字段映射](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/api/integrations/events.js#L68-L85)

## VitaBridge 展示

次数组、负重组、RIR/RPE、递减链、休息暂停次数和超级组动作进入统一的训练详情。递减链按一组统计，每段的重量乘次数都计入训练量。组标签保留原文字样，重量单位按源备注标为未注明。 [组文本生成规则](https://github.com/DuarteSantos8/openGym/blob/v1.4.5/frontend/src/lib/history.js#L162-L244)

包含时长、距离、分侧或未知细节的组仍可提供动作位置线索。无法计入次数和训练量的组保留在原始备注，详情的统计标明「已识别」。能识别的组及相邻动作照常显示。遇到截断也显示原始备注及已识别统计。
