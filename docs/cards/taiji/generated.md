# taiji 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| taiji_qishi | taiji_opening | sweep | 功能 | `taiji_qishi` | 800/400 | 5500 | 1.45 | 3 | 2/360°/0° | 0.8 |  |  | 25 W × 0.15 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.46 抬到下限 1.44 |
| taiji_qishi | taiji_close_sword | thrust | 入门 | `taiji_shangbu_hejian` | 600/300 | 2000 | 1.80 | 1 | 2.6/24°/0° | 0 |  |  | 20 W × 0.2 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |
| taiji_qishi | taiji_point_way | thrust | 入门 | `taiji_xianren_zhilu` | 650/350 | 3500 | 1.80 | 1 | 3.2/16°/0° | 0 |  |  | 20 W × 0.2 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |
| taiji_qishi | taiji_hornet | thrust | 常规 | `taiji_huangfeng_rudong` | 600/300 | 3500 | 1.90 | 1 | 2.7/24°/0° | 0.6 |  |  | 25 W × 0.2 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_qishi | taiji_dragonfly | quiver_thrust | 功能 | `taiji_qingting_dianshui` | 850/450 | 3500 | 1.80 | 1 | 2.7/20°/0° | 0 |  |  | 25 W × 0.2 s | 臂·爆发 ×0.85–1.2 | 倍率 1.36 抬到下限 1.80 |
| taiji_qishi | taiji_carp_leap | thrust | 常规 | `taiji_yutiao_longmen` | 600/300 | 3500 | 1.90 | 1 | 2.7/24°/0° | 1 |  |  | 25 W × 0.2 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_chaoshui | taiji_swallow_left | sweep | 群体 | `taiji_yanzi_chaoshui` | 750/400 | 5500 | 1.80 | 2 | 2.6/70°/0° | 0 |  | 1.0 格 | 30 W × 0.3 s | 臂、腰腹、腿·力量、爆发 ×0.8–1.35 | 倍率 1.08 抬到下限 1.80 |
| taiji_chaoshui | taiji_swallow_right | sweep | 群体 | `taiji_yanzi_chaoshui_you` | 650/350 | 5500 | 1.45 | 3 | 2.4/150°/0° | 0 |  |  | 30 W × 0.15 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |
| taiji_chaoshui | taiji_small_star | rising_cut | 功能 | `taiji_xiao_kuixing` | 600/350 | 4000 | 1.80 | 1 | 1.8/50°/0° | 0 | 是 |  | 25 W × 0.15 s | 臂、腰腹·力量 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |
| taiji_chaoshui | taiji_great_star | diagonal_cut | 常规 | `taiji_da_kuixing` | 850/450 | 5750 | 2.80 | 1 | 2.6/60°/0° | 0 |  |  | 25 W × 0.2 s | 臂、腰腹·力量 ×0.8–1.35 |  |
| taiji_chaoshui | taiji_whirlwind | sweep | 群体 | `taiji_zuoyou_xuanfeng` | 750/450 | 5500 | 1.45 | 4 | 2.4/360°/0° | 0.5 |  |  | 30 W × 0.3 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |
| taiji_chaoshui | taiji_bees_to_wood | return_cut | 常规 | `taiji_songfeng_rulin` | 800/350 | 4000 | 1.90 | 1 | 2.2/90°/180° | 0 |  |  | 25 W × 0.25 s | 臂、腰腹·爆发 ×0.8–1.3 | 倍率 1.60 抬到下限 1.90 |
| taiji_zhanchi | taiji_phoenix | diagonal_cut | 群体 | `taiji_fenghuang_zhanchi` | 750/400 | 4000 | 1.80 | 2 | 2.6/120°/0° | 0 |  |  | 30 W × 0.2 s | 臂、腰腹·力量 ×0.8–1.35 | 倍率 1.44 抬到下限 1.80 |
| taiji_zhanchi | taiji_dragon_tail | return_cut | 功能 | `taiji_wulong_baiwei` | 600/400 | 4000 | 1.80 | 1 | 2.2/100°/90° | 1.2 |  |  | 25 W × 0.15 s | 臂、腰腹·爆发 ×0.8–1.3 | 倍率 1.60 抬到下限 1.80 |
| taiji_zhanchi | taiji_lotus_wind | rising_cut | 功能 | `taiji_fengjuan_heye` | 700/400 | 4000 | 1.80 | 1 | 1.8/50°/0° | 0 | 是 | 1.0 格 | 25 W × 0.15 s | 臂、腰腹、腿·力量、爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |
| taiji_zhanchi | taiji_goose_draw | return_cut | 入门 | `taiji_sheyan_chou` | 450/300 | 4000 | 1.80 | 1 | 2.2/70°/0° | 0 |  | 1.5 格 | 20 W × 0.15 s | 臂、腰腹、腿·爆发 ×0.8–1.3 | 倍率 1.60 抬到下限 1.80 |
| taiji_zhanchi | taiji_dragon_claw | thrust | 常规 | `taiji_qinglong_tanzhao` | 800/450 | 3500 | 1.90 | 1 | 3.3/18°/0° | 0 |  |  | 25 W × 0.3 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_zhanchi | taiji_crane_wings | sweep | 群体 | `taiji_baihe_zhanchi` | 550/300 | 5500 | 1.45 | 3 | 2.4/200°/0° | 0 |  |  | 30 W × 0.2 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |
| taiji_chuansuo | taiji_fence_step | return_cut | 功能 | `taiji_zuoyou_kualan` | 550/300 | 4000 | 1.80 | 1 | 2.2/70°/0° | 1.5 |  |  | 25 W × 0.25 s | 臂、腰腹·爆发 ×0.8–1.3 | 倍率 1.60 抬到下限 1.80 |
| taiji_chuansuo | taiji_goose_shot | thrust | 常规 | `taiji_sheyan` | 550/300 | 3500 | 1.90 | 1 | 2.7/24°/0° | 0 |  |  | 25 W × 0.15 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_chuansuo | taiji_ape_fruit | thrust | 常规 | `taiji_baiyuan_xianguo` | 750/400 | 3500 | 1.90 | 1 | 3.1/24°/0° | 0 |  |  | 25 W × 0.25 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_chuansuo | taiji_shuttle | diagonal_cut | 功能 | `taiji_yunv_chuansuo` | 700/400 | 4000 | 1.90 | 1 | 2.6/60°/0° | 0 |  | 2.5 格 | 25 W × 0.15 s | 臂、腰腹、腿·力量、爆发 ×0.8–1.35 |  |
| taiji_chuansuo | taiji_tiger_tail | return_cut | 功能 | `taiji_baihu_jiaowei` | 550/300 | 4000 | 1.80 | 1 | 2.2/70°/0° | 0 | 是 |  | 25 W × 0.15 s | 臂、腰腹·爆发 ×0.8–1.3 | 倍率 1.60 抬到下限 1.80 |
| taiji_chuansuo | taiji_cat_pounce | thrust | 常规 | `taiji_lingmao_bushu` | 850/400 | 3500 | 1.90 | 1 | 2.7/24°/0° | 0 |  | 2.0 格 | 25 W × 0.3 s | 臂、腿·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_guiyuan | taiji_swallow_nest | return_cut | 群体 | `taiji_yanzi_ruchao` | 650/350 | 4000 | 1.80 | 2 | 2.2/90°/0° | 0.6 |  |  | 30 W × 0.15 s | 臂、腰腹·爆发 ×0.8–1.3 | 倍率 1.20 抬到下限 1.80 |
| taiji_guiyuan | taiji_coil_pillar | sweep | 终式 | `taiji_wulong_jiaozhu` | 800/400 | 9000 | 2.00 | 4 | 2.4/360°/0° | 1 |  |  | 40 W × 0.25 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 2.00 |
| taiji_guiyuan | taiji_lift_way | rising_cut | 功能 | `taiji_xianren_tuojia` | 650/350 | 4000 | 1.80 | 1 | 1.8/50°/0° | 0.8 | 是 |  | 25 W × 0.2 s | 臂、腰腹·力量 ×0.8–1.3 | 倍率 1.36 抬到下限 1.80 |
| taiji_guiyuan | taiji_plum_wind | sweep | 群体 | `taiji_fengsao_meihua` | 750/600 | 5500 | 1.45 | 3 | 2.4/360°/0° | 0 |  |  | 30 W × 0.2 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.86 抬到下限 1.44 |
| taiji_guiyuan | taiji_ivory_tablet | thrust | 常规 | `taiji_shoupeng_yahu` | 600/400 | 3500 | 1.90 | 1 | 2.7/24°/0° | 0 |  |  | 25 W × 0.15 s | 臂·爆发 ×0.8–1.3 | 倍率 1.36 抬到下限 1.90 |
| taiji_guiyuan | taiji_return_origin | sweep | 功能 | `taiji_baojian_guiyuan` | 600/300 | 5500 | 1.45 | 3 | 2.2/180°/0° | 1.5 |  |  | 25 W × 0.2 s | 臂、腰腹、腿·力量 ×0.8–1.35 | 倍率 0.46 抬到下限 1.44 |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| taiji_qishi | 1.39 | 0.4–0.7 |
| taiji_chaoshui | 1.11 | 0.4–0.7 |
| taiji_zhanchi | 1.19 | 0.4–0.7 |
| taiji_chuansuo | 1.27 | 0.4–0.7 |
| taiji_guiyuan | 1.08 | 0.4–0.7 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：以柔接刚：截、带、转为主，打出硬直再进

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| taiji_opening | 站位·逼退 | 基准 0.8 格 | 躯干 |  | 否 |
| taiji_close_sword | 站位·拉近 | 上步约 1 格 | 臂 |  | 否 |
| taiji_point_way | 时机·截击 | 对方起手窗口内点中就打断 | 躯干 仰→头 |  | 否 |
| taiji_hornet | 落点 | 直刺：平视刺胸腹（乱呼吸），抬头刺喉（眩晕） | 躯干 仰→头 |  | 否 |
| taiji_dragonfly | 落点 | 下点：平视点膝，低头点脚（腿伤） | 腿 |  | 否 |
| taiji_carp_leap | 接续 | 目标在硬直中：跳起刺，必落头（眩晕） | 头 | 硬直 | 否 |
| taiji_swallow_left | 落点 | 低抄：腿（腿伤），抬头抄腰 | 腿 仰→躯干 |  | 否 |
| taiji_swallow_right | 站位·换位 | 回抄时转到对方另一侧 | 腿 |  | 否 |
| taiji_small_star | 时机·加重 | 对方收招窗口内点中则加重 | 臂 |  | 否 |
| taiji_great_star | 落点 | 高位：主落头（眩晕），低头落臂 | 头｜低→臂 |  | 否 |
| taiji_whirlwind | 站位·逼退 | 左右两侧各推开约 0.5 格 | 躯干 |  | 否 |
| taiji_bees_to_wood | 接续 | 目标已臂伤（架不住）：送剑必落躯干且不被格挡 | 躯干 | 臂伤（架不住） | 否 |
| taiji_phoenix | 落点 | 横削：主落臂（臂伤），抬头落头 | 臂 仰→头 |  | 否 |
| taiji_dragon_tail | 站位·逼退 | 身后的人推开约 1.2 格 | 躯干 |  | 否 |
| taiji_lotus_wind | 时机·截击 | 卷开对方起手的兵器，打断 | 臂 |  | 否 |
| taiji_goose_draw | 站位·拉开 | 抽剑后撤约 1 格 | 臂 |  | 否 |
| taiji_dragon_claw | 时机·加重 | 对方收招窗口内探中则加重 | 躯干 仰→头 |  | 否 |
| taiji_crane_wings | 接续 | 目标在眩晕中：两侧两剑都中 | 躯干 | 眩晕 | 否 |
| taiji_fence_step | 站位·逼退 | 拦扫开约 1.5 格 | 躯干｜低→腿 |  | 否 |
| taiji_goose_shot | 落点 | 斜上刺：主落头（眩晕），低头落胸 | 头｜低→躯干 |  | 否 |
| taiji_ape_fruit | 时机·截击 | 平刺在对方起手窗口内命中就打断 | 躯干 |  | 否 |
| taiji_shuttle | 站位·换位 | 穿到对方身后 | 躯干 |  | 否 |
| taiji_tiger_tail | 接续 | 目标已臂伤：搅住兵器，对方硬直 | 臂 | 臂伤 | 否 |
| taiji_cat_pounce | 落点 | 低扑：主落腿（腿伤） | 腿 仰→躯干 |  | 否 |
| taiji_swallow_nest | 时机·加重 | 对方收招窗口内刺中则加重 | 躯干 |  | 否 |
| taiji_coil_pillar | 站位·绊倒 | 贴地绞，站不稳的人倒地 | 腿 |  | 否 |
| taiji_lift_way | 时机·截击 | 托开对方起手的兵器，打断 | 臂 仰→头 |  | 否 |
| taiji_plum_wind | 落点 | 环扫：平视扫腿（腿伤），抬头扫腰 | 腿 仰→躯干 |  | 否 |
| taiji_ivory_tablet | 接续 | 目标在硬直中：平送必落头（眩晕） | 躯干 仰→头 | 硬直 | 否 |
| taiji_return_origin | 站位·逼退 | 收势一推约 1.5 格 | 躯干 |  | 否 |

## 来源

- taiji_qishi：路边伤者临终相托（入门卷池）；学过此卷的卫道士死后掉落
- taiji_chaoshui：学过此卷的卫道士死后掉落；来犯队伍里会剑的掠夺者偶尔带着
- taiji_zhanchi：学过此卷的卫道士死后掉落；唤魔者藏书；劫镖护车得胜，镖头随赏银给
- taiji_chuansuo：学过此卷的唤魔者死后掉落；真炁档卫道士偶尔带着；守约送佩后，弟子代石榻老人给
- taiji_guiyuan：学过此卷的唤魔者死后掉落；真炁档卫道士极少带着；江湖榜榜首费听潮败后相赠，一人一次
