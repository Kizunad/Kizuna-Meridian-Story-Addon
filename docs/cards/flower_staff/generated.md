# flower_staff 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| flower_upper | flower_figure_eight | sweep | 群体 | `gun_wuhua_suibu` | 1150/550 | 4500 | 1.80 | 2 | 3/90°/0° | 0.5 |  | 1.0 格 | 30 W × 0.35 s | 腰腹、腿、臂·力量、爆发 ×0.75–1.4 | 倍率 1.20 抬到下限 1.80 |
| flower_upper | flower_pole_push | ram | 功能 | `gun_cheng_chenggao` | 700/650 | 4000 | 2.90 | 1 | 3/80°/0° | 1.2 | 是 |  | 25 W × 0.2 s | 腿、腰腹·力量 ×0.8–1.4 |  |
| flower_upper | flower_side_wheel | sweep | 群体 | `gun_wuhua_celun` | 850/600 | 4500 | 1.80 | 2 | 3/100°/90° | 0.6 |  |  | 30 W × 0.3 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 1.20 抬到下限 1.80 |
| flower_lower | flower_overhead_wheel | sweep | 群体 | `gun_wuhua_xuanding` | 1150/650 | 4500 | 1.45 | 4 | 3.2/360°/0° | 0.8 |  |  | 30 W × 0.25 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.96 抬到下限 1.44 |
| flower_lower | flower_water_split | rising_cut | 功能 | `gun_liao_fenshui` | 800/600 | 4500 | 3.50 | 1 | 3/45°/0° | 0 | 是 |  | 25 W × 0.2 s | 臂、腰腹·爆发 ×0.8–1.3 |  |
| flower_lower | flower_ferry_finale | finale | 终式 | `gun_xuan_dutou` | 1100/650 | 15000 | 2.40 | 4 | 3.5/360°/0° | 1 |  |  | 40 W × 0.3 s | 腰腹、腿、臂·力量 ×0.75–1.45 |  |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| flower_upper | 0.77 | 0.9–1.3 |
| flower_lower | 0.63 | 0.9–1.3 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：舞起来护身：花里截人、拍臂、挑颔、甩圆推开

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| flower_figure_eight | 时机·截击 | 盘花任一下在对方起手窗口内命中就打断 | 臂｜低→腿 |  | 否 |
| flower_pole_push | 站位·逼退 | 顶开约 1.2 格 | 躯干 |  | 否 |
| flower_side_wheel | 落点 | 侧拍：平视落臂（臂伤），抬头落头 | 臂 仰→头 |  | 否 |
| flower_overhead_wheel | 时机·加重 | 下砸撞上对方收招则加重 | 头｜低→臂 |  | 否 |
| flower_water_split | 接续 | 目标在硬直中：挑颔必落头（眩晕） | 头｜低→躯干 | 硬直 | 否 |
| flower_ferry_finale | 站位·逼退 | 一圈推开约 1 格 | 躯干 |  | 否 |

## 来源

- flower_upper：江湖榜第四席叶停桨败后相赠；劫镖护车得胜，站着的镖师另递一卷
- flower_lower：学过此卷的掠夺者死后掉落；学过此卷的唤魔者死后掉落
