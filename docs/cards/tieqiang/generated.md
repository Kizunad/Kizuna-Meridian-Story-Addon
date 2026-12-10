# tieqiang 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| tieqiang_zhongping | tieqiang_long_thrust | thrust | 常规 | `changbing_chuo` | 400/350 | 3500 | 1.90 | 1 | 4/16°/0° | 0 |  |  | 25 W × 0.2 s | 臂、腰腹·爆发 ×0.8–1.3 | M 中心借快兵档；倍率 1.36 抬到下限 1.90；冷却 中心借快兵档 |
| tieqiang_zhongping | tieqiang_sweep | sweep | 群体 | `changbing_sao` | 550/400 | 4500 | 1.45 | 3 | 3/150°/0° | 0.6 |  |  | 30 W × 0.25 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.96 抬到下限 1.44 |
| tieqiang_zhongping | tieqiang_lift | rising_cut | 功能 | `changbing_tiao` | 350/350 | 4500 | 3.50 | 1 | 3/40°/0° | 0 |  |  | 25 W × 0.2 s | 臂、腰腹·爆发 ×0.8–1.3 |  |
| tieqiang_zhongping | tieqiang_turn_thrust | return_cut | 功能 | `changbing_huishen` | 500/400 | 4000 | 1.80 | 1 | 3/20°/180° | 0 |  |  | 25 W × 0.25 s | 腿、腰腹、臂·爆发 ×0.8–1.35 | M 中心借快兵档；倍率 1.60 抬到下限 1.80；冷却 中心借快兵档 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| tieqiang_zhongping | 0.67 | 0.9–1.3 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：控距离：戳截击、扫逼退、挑打臂、回身换位

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| tieqiang_long_thrust | 时机·截击 | 对方起手窗口内戳中就打断那一式 | 躯干｜低→腿 仰→头 |  | 否 |
| tieqiang_sweep | 站位·逼退 | 基准 0.6 格，按双方力量、体重、站姿、腿伤缩放 | 躯干｜低→腿 |  | 否 |
| tieqiang_lift | 落点 | 挑打臂：平视挑持兵的臂（臂伤，握不稳出手慢），抬头挑头，低头挑胸 | 臂｜低→躯干 仰→头 |  | 否 |
| tieqiang_turn_thrust | 站位·换位 | 虚引后回身，和对方互换位置 | 躯干 |  | 否 |

## 来源

- tieqiang_zhongping：路边伤者临终相托（入门卷池）；学过此卷的卫道士死后掉落；学过此卷的掠夺者死后掉落
