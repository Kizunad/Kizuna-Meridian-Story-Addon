# ghost_saber 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ghost_saber_one | ghost_crotch_lift | rising_cut | 常规 | `dao_houliao_dicao` | 500/650 | 4000 | 1.90 | 1 | 2.5/55°/0° | 0 |  |  | 25 W × 0.25 s | 臂、腿、腰腹·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| ghost_saber_one | ghost_rib_hook | diagonal_cut | 常规 | `dao_pumo_fanmo` | 400/550 | 4000 | 1.90 | 1 | 2.2/70°/0° | 0 |  |  | 25 W × 0.2 s | 腰腹、臂·力量 ×0.8–1.4 |  |
| ghost_saber_one | ghost_neck_flick | rising_cut | 功能 | `dao_puliao_tiaohou` | 350/600 | 4000 | 1.80 | 1 | 2.5/55°/0° | 0 |  | 0.8 格 | 25 W × 0.15 s | 臂、腿、腰腹·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| ghost_saber_one | 0.61 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：残本：只打下盘往上挑，打完收势长

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| ghost_crotch_lift | 落点 | 贴地反撩：主落腿（腿伤），抬头撩腹 | 腿 仰→躯干 |  | 否 |
| ghost_rib_hook | 时机·加重 | 对方收招窗口内抹肋则加重 | 躯干 |  | 否 |
| ghost_neck_flick | 接续 | 目标已腿伤（站不稳）：挑喉必落头（眩晕） | 头｜低→躯干 | 已腿伤 | 否 |

## 来源

- ghost_saber_one：鬼市旧书摊偶有一册，脏货，别处没有；庙中旧书摊的货架
