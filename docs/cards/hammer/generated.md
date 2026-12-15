# hammer 生成稿

<!-- 由式卡生成（Kizuna-Meridian-Technique-Framework/scripts/technique_card.py gen），不要手改；改式卡后重跑 -->

每式的时刻取自 PA 剪辑（到位 = impact_window 末，整招 = 剪辑长），数值 = 式型回归中心 × exp(σ × 偏离) × power_scale，再按定位兜底（pipeline.toml）。「备注」列是生成器做过的取舍，合前看一眼。

| 卷 | 式 | 式型 | 定位 | 剪辑 | 起手/收势 ms | 冷却 ms | 倍率 | 人数 | 距离/角度/朝向 | 击退 | 破盾 | 位移 | 做功（臂） | 身体加成 | 备注 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| hammer_upper | hammer_knock | opener | 入门 | `chui_duanchui` | 600/500 | 1500 | 2.25 | 1 | 2.5/40°/0° | 1 |  |  | 20 W × 0.2 s | 臂、腰腹·力量 ×0.8–1.35 |  |
| hammer_upper | hammer_hook | hook | 功能 | `chui_gouyan` | 600/550 | 5750 | 2.40 | 1 | 3/70°/0° | 0.5 | 是 |  | 25 W × 0.2 s | 腰腹、臂·力量 ×0.8–1.4 |  |
| hammer_upper | hammer_cleave | heavy_cleave | 群体 | `chui_bengdi` | 700/600 | 5750 | 2.10 | 3 | 3/120°/0° | 0.8 |  |  | 30 W × 0.2 s | 腰腹、腿、臂·力量 ×0.75–1.5 |  |
| hammer_lower | hammer_ram | ram | 常规 | `chui_hengzhuang` | 600/550 | 4000 | 2.90 | 1 | 3/90°/0° | 1.5 | 是（连盾带人） | 3.0 格 | 25 W × 0.15 s | 腿、腰腹·爆发 ×0.8–1.4 |  |
| hammer_lower | hammer_close | ram | 群体 | `chui_puzhuang` | 650/550 | 4000 | 2.15 | 2 | 3/90°/0° | 1 |  | 2.0 格 | 30 W × 0.25 s | 腿、腰腹·爆发 ×0.8–1.4 |  |
| hammer_lower | hammer_finale | finale | 终式 | `chui_xuanzhen` | 750/550 | 15000 | 2.40 | 4 | 3.8/360°/0° | 1.2 |  |  | 40 W × 0.2 s | 腿、腰腹、臂·力量 ×0.75–1.45 |  |

## 整卷占用率 U（规划 39 §2.1）

| 卷 | U | 节奏档目标 |
|---|---|---|
| hammer_upper | 0.77 | 0.9–1.3 |
| hammer_lower | 0.53 | 0.9–1.3 |

## 伤害之外（总表 forms-twist；「落点」已进目录 placement，其余三类等结算字段）

打法：砸开架势：先截、钩近，撞开砸倒

| 式 | 类别 | 效果（事实稿，待 Gemini） | 落点 | 要目标先有 | 改动作 |
|---|---|---|---|---|---|
| hammer_knock | 时机·截击 | 端锤直点，对方起手窗口内命中就打断 | 躯干 |  | 否 |
| hammer_hook | 站位·拉近 | 锤沿钩住盾把人带近约 1 格 | 臂 |  | 否 |
| hammer_cleave | 落点 | 过顶砸：主落头（眩晕），低头砸肩臂 | 头｜低→臂 |  | 否 |
| hammer_ram | 站位·逼退 | 基准 1.5 格 | 躯干 |  | 否 |
| hammer_close | 接续 | 目标已破盾：撞倒（倒地）；没破只逼退 | 躯干 | 已破盾 | 否 |
| hammer_finale | 站位·绊倒 | 震地一圈，站不稳的人倒地 | 腿 仰→躯干 |  | 否 |

## 来源

- hammer_upper：卫道士死后偶尔掉落；掠夺者死后掉落
- hammer_lower：真炁卫道士死后少见掉落；唤魔者藏书里偶见；村外擂连守三场，发赏人随赏银给
