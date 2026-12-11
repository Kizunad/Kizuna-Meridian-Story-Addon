# ghost_claw 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ghost_claw_one | ghost_half_rake | hook | 常规 | `quanjiao_zhua_banzhua` | 550/900 | 4500 | 3.50 | 1 | 3/60°/0° | 0.3 |  |  | 100 W × 0.2 s | 臂·力量 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| ghost_claw_one | ghost_low_scrape | hook | 常规 | `quanjiao_zhua_guadi_off` | 650/950 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.25 s | 臂·力量 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| ghost_claw_one | ghost_poison_nail | thrust | 功能 | `quanjiao_dian_chuxiu` | 600/950 | 3500 | 1.80 | 1 | 2.7/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.80 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| ghost_claw_one | 0.81 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：残页：一式变招截人、一式刮腿、一式划了就跑

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| ghost_half_rake | 时机·截击 | 对方起手时半途改按，打断 | 臂｜低→躯干 |  | 否 |
| ghost_low_scrape | 落点 | 低爪：主落腿（腿伤）加迟滞 | 腿 |  | 否 |
| ghost_poison_nail | 站位·拉开 | 划完后跳约 1 格 | 臂 仰→头 |  | 否 |

## 来源

- ghost_claw_one：鬼市旧书摊偶有一册，脏货，别处没有；庙中旧书摊的货架
