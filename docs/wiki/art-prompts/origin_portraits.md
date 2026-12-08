# 出身画像

新版选出身界面（签筒抽签）在签文纸上画每个出身的画像。本仓三个出身的画像在
`fabric/src/main/resources/assets/meridian_story/textures/gui/origin/` 下，文件名就是出身 ID 的后半段：

| 出身 | 画像 | 画的是什么 | 出图提示词 |
|---|---|---|---|
| 平常出身 `meridian_story:ordinary` | `ordinary.png` | 蹲在泥灶旁扇火的少年 | `origin_portrait_ordinary_prompt.txt` |
| 天煞孤星 `meridian_story:lone_star` | `lone_star.png` | 驿路上背包袱的行人，头顶一颗孤星 | `origin_portrait_lone_star_prompt.txt` |
| 剑冢守墓人 `meridian_story:grave_keeper` | `grave_keeper.png` | 守在冢碑前的佩剑人 | `origin_portrait_grave_keeper_prompt.txt` |

各 160×160、透明底。三张各自出图，不共用。新加出身时照这个路径放一张自己的画像；没有画像的出身，界面用它的物品图标顶替。
