# 已被取代的原型

**不要照着这些实现。** 它们只保留下来解释"为什么最后选了现在这版"。

| 文件 | 它是什么 | 被谁取代 |
|---|---|---|
| `detail_cards.html` | 指标头 / 图 / 读数 装进卡片的三种方案对比（A 整卡收束 / B 三段档案 / C 图优先） | `detail_weight.html` 的 W5 —— A 的骨架保留了，但整页结构换成了上下三段 |
| `detail_trend.html` | 下半部分「周月概览」的三种形态（图+明细 / 日历热力格 / 汇总数字） | `detail_weight.html` + `detail_metrics.html` —— 结论是周月不放图，只放四个汇总数字 |
| `detail_final.html` | 早期融合版（今日概要 + 周月汇总 + 逐日明细） | `detail_weight.html` 的 W5 —— 这个版本还是「先图后数」，W5 改成了「先数后趋势」 |
| `hr_readability.html` | 全天心率尖峰可读性的 A/E/F/D 四方案对比 | `hr_ecg_wave.html` —— 方案 E（事件带标注）的思路被吸收，但最终实现是去噪 + LTTB + 锐利折线 |

## 这几份里仍然有效的结论

- `detail_cards.html`：「心率曲线为什么重画」那段 —— 点太密、实色面积过重、没有参照线，会看起来像一团抖动的色带
- `detail_trend.html`：去掉周月趋势图的理由 —— 柱子没轴没目标线，读不出结论
- `detail_final.html`：「上下怎么连起来」—— 顶部选中日期是唯一状态源
- `hr_readability.html`：「为什么否决分桶」—— 10 分钟活动占 24 小时横轴不到 1%，分桶后仍是 2 像素

这些结论已经抄进 `../decisions.md`，看那份就够了。
