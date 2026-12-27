# through_palm 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| through_upper | through_chest_press | inch_power | 常规 | `quanjiao_tuizhang_tiexiong` | 550/550 | 4500 | 3.50 | 1 | 1.8/60°/0° | 0.4 |  |  | 100 W × 0.2 s | 腿、腰腹、臂·力量 ×0.75–1.4 | M 中心借重兵档；冷却 中心借重兵档 |
| through_upper | through_belly_twin | inch_power | 常规 | `quanjiao_tuizhang_shuangan` | 600/650 | 4500 | 3.50 | 1 | 1.8/60°/0° | 0.3 |  |  | 100 W × 0.2 s | 腿、腰腹、臂·力量 ×0.75–1.4 | M 中心借重兵档；冷却 中心借重兵档 |
| through_upper | through_side_slap | diagonal_cut | 常规 | `quanjiao_pizhang_pailei_off` | 400/550 | 4000 | 1.90 | 1 | 2/60°/0° | 0.4 |  |  | 100 W × 0.2 s | 臂、腰腹·力量 ×0.8–1.3 |  |
| through_lower | through_back_palm | inch_power | 功能 | `quanjiao_tuizhang_fanan` | 650/650 | 4500 | 3.50 | 1 | 1.8/60°/180° | 0.6 |  |  | 100 W × 0.2 s | 腿、腰腹、臂·力量 ×0.75–1.4 | M 中心借重兵档；冷却 中心借重兵档 |
| through_lower | through_double_heart | inch_power | 常规 | `quanjiao_tuizhang_hezhang` | 700/800 | 4500 | 3.50 | 1 | 2/60°/0° | 1 |  | 0.8 格 | 100 W × 0.2 s | 腿、腰腹、臂·力量、爆发 ×0.75–1.4 | M 中心借重兵档；冷却 中心借重兵档 |
| through_lower | through_stake_finale | sweep | 群体 | `quanjiao_baiquan_sanzhuang` | 950/650 | 5500 | 1.45 | 3 | 2.2/90°/0° | 0.8 |  |  | 116.67 W × 0.2 s | 腰腹、臂·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| through_upper | 0.61 | 0.4–0.7 |
| through_lower | 0.70 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：按部位分路：俯仰定胸还是腹，内伤走哪一路，叠深了震心

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| through_chest_press | 落点 | 只打躯干；打中胸口伤胸肺，打中肚腹伤腹中 | 躯干 |  | 否 |
| through_belly_twin | 时机·加重 | 对方收招窗口内按中，内伤多一档 | 躯干 |  | 否 |
| through_side_slap | 站位·换位 | 让步到对方侧面再拍 | 躯干 |  | 否 |
| through_back_palm | 时机·截击 | 背后来人起手窗口内按中就打断 | 躯干 |  | 否 |
| through_double_heart | 接续 | 目标已有胸肺路内伤：再加一档并乱呼吸 | 躯干 | 已有胸肺路内伤 | 否 |
| through_stake_finale | 站位·逼退 | 三人往侧面推开约 0.8 格 | 躯干 |  | 否 |

## 来源

- through_upper：江湖榜第三席关泊声败后相赠；书铺先生有售
- through_lower：学过此卷的唤魔者死后常能得到；这一卷没有别的来路，真炁篇又要先读它；幻术师身上偶见
