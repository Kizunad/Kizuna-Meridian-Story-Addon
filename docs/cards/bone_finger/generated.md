# bone_finger 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| bone_upper | bone_arm_line | thrust | 常规 | `quanjiao_dian_xunbi_off` | 600/550 | 3500 | 1.90 | 1 | 2/60°/0° | 0 |  |  | 100 W × 0.15 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| bone_upper | bone_navel_press | thrust | 常规 | `quanjiao_dian_ningqi` | 550/600 | 3500 | 1.90 | 1 | 1.8/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| bone_upper | bone_spine_drive | thrust | 功能 | `quanjiao_dian_shanbei` | 650/800 | 3500 | 1.80 | 1 | 2.2/60°/180° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.80 |
| bone_lower | bone_crown_tap | thrust | 功能 | `quanjiao_dian_kouding` | 700/650 | 3500 | 1.80 | 1 | 2/60°/0° | 0 |  |  | 100 W × 0.15 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.80 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| bone_upper | 0.79 | 0.4–0.7 |
| bone_lower | 0.28 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：沿经脉越点越深：点臂、拧脐、透脊、叩顶

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| bone_arm_line | 落点 | 沿臂点：经脉内伤落在臂（出手慢） | 臂 |  | 否 |
| bone_navel_press | 时机·加重 | 对方收招窗口内点中，内伤多一档 | 躯干 |  | 否 |
| bone_spine_drive | 站位·换位 | 闪到身后点脊 | 躯干 |  | 否 |
| bone_crown_tap | 接续 | 目标已有经脉内伤：加两档并眩晕 | 头 | 已有经脉内伤 | 否 |

## 来源

- bone_upper：劝住走火入魔的修士之后，赶来的同门取来相赠；学过此卷的唤魔者死后少见掉落
- bone_lower：学过此卷的幻术师死后少见掉落；学过此卷的唤魔者死后极少掉落
