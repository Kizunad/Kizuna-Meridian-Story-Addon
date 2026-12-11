# kaishan 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| kaishan_pozhang | kaishan_chop | diagonal_cut | 入门 | `quanjiao_pizhang_off` | 450/400 | 4000 | 1.90 | 1 | 2.6/60°/0° | 0.3 |  |  | 66.67 W × 0.15 s | 臂、腰腹·力量 ×0.8–1.3 | M 中心借快兵档；冷却 中心借快兵档；距离 中心借快兵档 |
| kaishan_pozhang | kaishan_push | inch_power | 功能 | `quanjiao_tuizhang` | 400/500 | 4500 | 3.50 | 1 | 3/60°/0° | 1.2 |  |  | 100 W × 0.25 s | 腿、腰腹、臂·力量 ×0.75–1.4 |  |
| kaishan_pozhang | kaishan_knee | ram | 功能 | `quanjiao_xizhuang` | 500/700 | 4000 | 2.90 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.2 s | 腿、腰腹·爆发 ×0.8–1.3 |  |
| kaishan_pozhang | kaishan_leg_sweep | roundhouse | 功能 | `quanjiao_saotui` | 800/750 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.25 s | 腿、腰腹·爆发 ×0.8–1.3 |  |
| kaishan_pozhang | kaishan_swing | sweep | 群体 | `quanjiao_baiquan` | 350/350 | 4500 | 1.80 | 2 | 3/90°/0° | 0.6 |  |  | 116.67 W × 0.15 s | 腰腹、臂·力量 ×0.8–1.35 | 倍率 1.20 抬到下限 1.80 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| kaishan_pozhang | 0.96 | 0.9–1.3 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：破架势：推掌逼退、劈掌乱呼吸、膝撞打躯干、扫腿绊倒

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| kaishan_chop | 落点 | 从上往下：平视劈锁骨（躯干，乱呼吸），抬头劈面门（眩晕） | 躯干 仰→头 |  | 否 |
| kaishan_push | 站位·逼退 | 基准 1.2 格，按双方力量、体重、站姿缩放 | 躯干 |  | 否 |
| kaishan_knee | 时机·加重 | 对方收招前倾时提膝撞躯干，加重并乱呼吸 | 躯干 |  | 否 |
| kaishan_leg_sweep | 接续 | 目标已腿伤：必倒；没伤不倒，只踉跄 | 腿 | 已腿伤 | 否 |
| kaishan_swing | 时机·截击 | 兜扫两人，谁在起手窗口内就打断谁 | 躯干 仰→头 |  | 否 |

## 来源

- kaishan_pozhang：路边伤者临终相托（入门卷池）；学过此卷的卫道士死后掉落
