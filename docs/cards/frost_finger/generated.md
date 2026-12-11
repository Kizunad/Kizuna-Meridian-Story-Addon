# frost_finger 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| frost_one | frost_chest_jab | thrust | 常规 | `quanjiao_dian_ningzhi` | 600/550 | 3500 | 1.90 | 1 | 2.2/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| frost_one | frost_flick | thrust | 常规 | `quanjiao_dian_tanzhi_off` | 500/500 | 3500 | 1.90 | 1 | 2/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·爆发 ×0.9–1.15 | 倍率 1.36 抬到下限 1.90 |
| frost_one | frost_palm_seal | inch_power | 群体 | `quanjiao_tuizhang_fubing` | 650/750 | 4500 | 2.65 | 2 | 1.8/60°/0° | 0 |  |  | 116.67 W × 0.25 s | 腿、腰腹、臂·力量 ×0.75–1.4 | M 中心借重兵档；冷却 中心借重兵档 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| frost_one | 0.71 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：先慢再冻：弹指截人，迟滞了再覆冰

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| frost_chest_jab | 落点 | 点胸：冰封加乱呼吸，抬头点颈 | 躯干 仰→头 |  | 否 |
| frost_flick | 时机·截击 | 弹指最快，对方起手窗口内弹中就打断 | 躯干 仰→头 |  | 否 |
| frost_palm_seal | 接续 | 目标已迟滞：冰封时长加长 | 躯干 | 已迟滞 | 否 |

## 来源

- frost_one：路边伤者临终相托；学过此卷的女巫死后掉落
