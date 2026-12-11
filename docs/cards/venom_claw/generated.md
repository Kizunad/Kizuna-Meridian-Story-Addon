# venom_claw 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| venom_upper | venom_face_rake | hook | 常规 | `quanjiao_zhua_fumian` | 550/750 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·力量 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| venom_upper | venom_gut_dig | hook | 常规 | `quanjiao_zhua_yangshou_off` | 550/750 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.15 s | 臂·力量 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| venom_upper | venom_twin_pounce | hook | 功能 | `quanjiao_zhua_hekou` | 600/900 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  | 1.2 格 | 100 W × 0.2 s | 臂、腿·力量、爆发 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| venom_lower | venom_wrist_scratch | hook | 功能 | `quanjiao_zhua_raowan_off` | 500/800 | 4500 | 3.50 | 1 | 3/60°/0° | 0 |  |  | 100 W × 0.2 s | 臂·力量 ×0.85–1.25 | M 中心借重兵档；冷却 中心借重兵档；距离 中心借重兵档 |
| venom_lower | venom_spin_rake | sweep | 群体 | `quanjiao_baiquan_luannao` | 700/1000 | 5500 | 1.45 | 3 | 2.4/180°/0° | 0 |  |  | 116.67 W × 0.2 s | 腰腹、臂·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| venom_upper | 0.70 | 0.4–0.7 |
| venom_lower | 0.46 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：抓脸抓腹叠毒，有毒再挂慢毒

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| venom_face_rake | 落点 | 抓脸：主落头（眩晕），低头抓胸 | 头｜低→躯干 |  | 否 |
| venom_gut_dig | 时机·加重 | 对方收招窗口内掏中，毒多一层 | 躯干 |  | 否 |
| venom_twin_pounce | 站位·拉近 | 扑进约 1.2 格合扣 | 躯干 |  | 否 |
| venom_wrist_scratch | 落点 | 划腕：主落臂（臂伤），慢毒留在臂上 | 臂 |  | 否 |
| venom_spin_rake | 接续 | 目标已中毒：再挂慢毒一档；没中毒只挂毒 | 躯干 仰→头 | 已中毒 | 否 |

## 来源

- venom_upper：学过此卷的女巫死后掉落；学过此卷的唤魔者死后少见掉落
- venom_lower：学过此卷的女巫死后少见掉落；学过此卷的唤魔者死后极少掉落
