# escort_saber 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| escort_upper | escort_flat_slap | diagonal_cut | 常规 | `dao_pumo_beipai` | 350/300 | 4000 | 1.90 | 1 | 2.5/70°/0° | 0.8 |  |  | 25 W × 0.15 s | 腰腹、臂·力量 ×0.8–1.4 |  |
| escort_upper | escort_press_chop | diagonal_cut | 常规 | `dao_xiepi_yaza` | 400/350 | 4000 | 1.90 | 1 | 2.5/70°/0° | 0.6 |  |  | 25 W × 0.2 s | 腰腹、臂·力量 ×0.8–1.4 |  |
| escort_upper | escort_ring_sweep | sweep | 群体 | `dao_tiedi_huansao` | 500/450 | 5500 | 1.45 | 3 | 2.8/240°/0° | 0.6 |  |  | 30 W × 0.2 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.86 抬到下限 1.44 |
| escort_lower | escort_rear_cut | return_cut | 功能 | `dao_cebai_jiehou` | 450/500 | 4000 | 1.80 | 1 | 2.5/80°/180° | 0.5 |  |  | 25 W × 0.2 s | 腿、腰腹、臂·爆发 ×0.8–1.35 | 倍率 1.60 抬到下限 1.80 |
| escort_lower | escort_shoulder_ram | diagonal_cut | 群体 | `dao_puliao_kangzhuang` | 400/400 | 4000 | 1.80 | 2 | 3/90°/0° | 1 |  | 1.5 格 | 30 W × 0.2 s | 腰腹、臂、腿·力量、爆发 ×0.8–1.4 | 倍率 1.44 抬到下限 1.80 |
| escort_lower | escort_gate_close | sweep | 终式 | `dao_dinghuan` | 800/500 | 5500 | 2.00 | 4 | 3/360°/0° | 1 |  |  | 40 W × 0.2 s | 腰腹、腿、臂·力量 ×0.75–1.4 | 倍率 0.86 抬到下限 2.00 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| escort_upper | 0.44 | 0.4–0.7 |
| escort_lower | 0.55 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：护人：把人推开、推远，不追

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| escort_flat_slap | 站位·逼退 | 刀背拍，基准 0.8 格 | 躯干 仰→头 |  | 否 |
| escort_press_chop | 落点 | 压砸：平视落肩臂（臂伤），抬头落头，低头落胸 | 臂｜低→躯干 仰→头 |  | 否 |
| escort_ring_sweep | 时机·截击 | 环扫三人，谁在起手窗口内就打断谁 | 躯干｜低→腿 |  | 否 |
| escort_rear_cut | 落点 | 身后低砍：主落小腿（腿伤） | 腿 仰→躯干 |  | 否 |
| escort_shoulder_ram | 接续 | 目标已腿伤：撞倒（倒地）；没伤只逼退 | 躯干 | 已腿伤 | 否 |
| escort_gate_close | 站位·逼退 | 一圈都推开约 1 格 | 躯干 |  | 否 |

## 来源

- escort_upper：劫镖时护车得胜，镖头随赏银递上；书铺先生有售；学过此卷的掠夺者死后掉落
- escort_lower：劫镖的山贼头目随身带着，死后掉落；卫道士死后偶尔掉落
