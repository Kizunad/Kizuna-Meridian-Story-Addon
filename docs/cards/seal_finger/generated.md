# seal_finger 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| seal_upper | seal_shoulder_tap | thrust | 常规 | `quanjiao_dian_dianjian` | 500/550 | 3500 | 1.90 | 1 | 2/60°/0° | 0 |  | 0.5 格 | 100 W × 0.15 s | 臂、腿·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| seal_upper | seal_knee_tap | thrust | 常规 | `quanjiao_dian_chuoxi_off` | 500/800 | 3500 | 1.90 | 1 | 1.8/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| seal_upper | seal_twin_tap | thrust | 常规 | `quanjiao_dian_shuanglian` | 600/550 | 3500 | 1.90 | 1 | 2/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| seal_lower | seal_back_tap | thrust | 功能 | `quanjiao_dian_jiebei` | 750/1000 | 3500 | 1.80 | 1 | 2/60°/180° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.80 |
| seal_lower | seal_leap_tap | thrust | 功能 | `quanjiao_dian_yuesuo` | 700/750 | 3500 | 1.80 | 1 | 2/60°/0° | 0 |  | 1.5 格 | 100 W × 0.2 s | 臂、腿·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.80 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| seal_upper | 0.75 | 0.4–0.7 |
| seal_lower | 0.63 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：点哪儿封哪儿：点肩封臂、点膝封腿，续点加长

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| seal_shoulder_tap | 落点 | 点肩：臂被封（出手慢），抬头点颈（点穴） | 臂 仰→头 |  | 否 |
| seal_knee_tap | 落点 | 戳膝：腿被封（迟滞） | 腿 |  | 否 |
| seal_twin_tap | 接续 | 目标已被点穴或迟滞：时长续上加长 | 躯干 仰→头 | 已被点穴或迟滞 | 否 |
| seal_back_tap | 站位·换位 | 旋到对方身后点背 | 躯干 |  | 否 |
| seal_leap_tap | 时机·截击 | 跃下点中起手的人，打断 | 臂 |  | 否 |

## 来源

- seal_upper：江湖榜第二席姜照砚败后相赠；学过此卷的唤魔者死后掉落
- seal_lower：守约送佩后，弟子代石榻上的老人相赠；幻术师身上偶见
