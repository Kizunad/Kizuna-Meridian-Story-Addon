# ferry_spear 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ferry_upper | ferry_knee_point | thrust | 常规 | `changbing_chuo_dianxi` | 350/350 | 3500 | 1.90 | 1 | 3.5/16°/0° | 0 |  |  | 25 W × 0.15 s | 臂、腰腹·爆发 ×0.8–1.3 | M 中心借快兵档；倍率 1.36 抬到下限 1.90；冷却 中心借快兵档 |
| ferry_upper | ferry_shield_lift | rising_cut | 功能 | `changbing_tiao_shudun` | 400/400 | 4500 | 3.50 | 1 | 3/40°/0° | 0 | 是 |  | 25 W × 0.2 s | 臂、腰腹·爆发 ×0.8–1.3 |  |
| ferry_upper | ferry_throat_thrust | thrust | 常规 | `changbing_chuo_suohou` | 400/350 | 3500 | 1.90 | 1 | 4/16°/0° | 0 |  |  | 25 W × 0.2 s | 臂、腰腹·爆发 ×0.8–1.3 | M 中心借快兵档；倍率 1.36 抬到下限 1.90；冷却 中心借快兵档 |
| ferry_lower | ferry_return_horse | return_cut | 功能 | `changbing_huishen_chema` | 550/450 | 4000 | 1.80 | 1 | 3.5/20°/180° | 0 |  | 1.5 格 | 25 W × 0.25 s | 腿、腰腹、臂·爆发 ×0.8–1.35 | M 中心借快兵档；倍率 1.60 抬到下限 1.80；冷却 中心借快兵档 |
| ferry_lower | ferry_low_sweep | sweep | 群体 | `changbing_sao_tiedi` | 550/400 | 4500 | 1.45 | 3 | 3/160°/0° | 0.4 |  |  | 30 W × 0.25 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.96 抬到下限 1.44 |
| ferry_lower | ferry_mast_finale | sweep | 终式 | `changbing_lun` | 800/500 | 4500 | 2.00 | 4 | 3.2/330°/0° | 0.8 |  |  | 40 W × 0.2 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.96 抬到下限 2.00 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| ferry_upper | 0.49 | 0.9–1.3 |
| ferry_lower | 0.60 | 0.9–1.3 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：打高低：俯仰改落点，挑开再锁喉，下卷回身扫踝

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| ferry_knee_point | 落点 | 低戳：平视主落膝（腿伤），抬头落腹 | 腿 仰→躯干 |  | 否 |
| ferry_shield_lift | 时机·截击 | 对方起手窗口内挑中就打断那一式（另带破盾） | 臂 |  | 否 |
| ferry_throat_thrust | 接续 | 目标在硬直中：必落喉（眩晕） | 头｜低→躯干 | 硬直 | 否 |
| ferry_return_horse | 站位·拉开 | 撤步约 1.5 格再回刺，拉开和身前对手的距离 | 躯干 |  | 否 |
| ferry_low_sweep | 站位·绊倒 | 扫踝：站不稳的人倒地 | 腿 |  | 否 |
| ferry_mast_finale | 时机·加重 | 过顶抡劈撞上对方收招则加重 | 头｜低→臂 |  | 否 |

## 来源

- ferry_upper：路边伤者临终相托（入门卷池）；学过此卷的掠夺者死后掉落；兵器铺掌柜跟着矛一起卖
- ferry_lower：学过此卷的唤魔者死后掉落；卫道士死后偶尔掉落；劫镖护车得胜，还站着的镖师另递一卷
