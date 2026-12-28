package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.Kind;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.Profile;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;

/**
 * 剧情人物挨打怎么办（用户 12-15）：每位人物一条反应配置，人到场时挂上。类别是人物设定，推荐见会话仓
 * handoff/i5-c4-c8-work/npc-react/INVENTORY.md「推荐类」一列，用户改了就改这里。
 */
final class StoryReactions {
    /** 会武、一次性的人：还手，三成血以下逃，逃远就走。 */
    static final String FIGHTER = "meridian_story:fighter";
    /** 会武、有岗位的人（坐镇的席主、看场子的）：还手，三成血以下逃，一日后回岗；附近有人挨打也来管。 */
    static final String WARDEN = "meridian_story:warden";
    /** 不会武的一次性的人：逃。 */
    static final String FLEER = "meridian_story:fleer";
    /** 不会武、跟着玩家走的人（借宿脚夫）：逃，躲两分钟回原处。 */
    static final String SHY = "meridian_story:shy";
    /** 不会武的一次性的人：先求饶，再挨打就逃。 */
    static final String PLEADER = "meridian_story:pleader";
    /** 有岗位、不会武的人（掌柜、摊主）：先求饶，再挨打就逃，一日后回岗。 */
    static final String KEEPER = "meridian_story:keeper";
    /** 被绑着、躺着、垂死，跑不了的人：只求饶。 */
    static final String HELPLESS = "meridian_story:helpless";
    /** 站着不走、打不死的剑客（陈恪）：就地还手，不逃。 */
    static final String DUELIST = "meridian_story:duelist";
    /** 主线上的前辈（周前辈）：还手，三成血以下逃，收手后走回原处；被玩家打死就永不再来（用户 12-18）。 */
    static final String ELDER = "meridian_story:elder";

    /** 占着山寨的人：还手，不逃（打到认输的线由 DivineGuardians 收手），近处有人动手他也过来管；一日后回原处。 */
    static final String CHAMPION = "meridian_story:champion";
    /** 独自练功的人（寒玉洞）：同上，只是不管旁人的架，自己挨了打才动手。 */
    static final String RECLUSE = "meridian_story:recluse";

    private static final int DAY = 24000;

    private StoryReactions() { }

    static void register() {
        HumanoidReactions.define(FIGHTER, new Profile(Kind.FIGHT, null, 0, 0.3F, false));
        HumanoidReactions.define(WARDEN, new Profile(Kind.FIGHT, null, DAY, 0.3F, true));
        HumanoidReactions.define(CHAMPION, new Profile(Kind.FIGHT, null, DAY, 0, true));
        HumanoidReactions.define(RECLUSE, new Profile(Kind.FIGHT, null, DAY, 0, false));
        HumanoidReactions.define(FLEER, new Profile(Kind.FLEE, null, 0, 0, false));
        HumanoidReactions.define(SHY, new Profile(Kind.FLEE, null, 2400, 0, false));
        HumanoidReactions.define(PLEADER, new Profile(Kind.PLEAD_THEN_FLEE, null, 0, 0, false));
        HumanoidReactions.define(KEEPER, new Profile(Kind.PLEAD_THEN_FLEE, null, DAY, 0, false));
        HumanoidReactions.define(HELPLESS, new Profile(Kind.PLEAD, null, 0, 0, false));
        HumanoidReactions.define(DUELIST, new Profile(Kind.FIGHT, null, 0, 0, false));
        HumanoidReactions.define(ELDER, new Profile(Kind.FIGHT, null, DAY / 2, 0.3F, false));
    }

    /** 挂上反应；{@code side} 同一场戏的人用同一个（案号、场地），{@code home} 有岗位的人填岗位。 */
    static void assign(Mob mob, String profile, String side, BlockPos home) {
        HumanoidReactions.assign(mob, profile, side, home);
    }

    static void assign(Mob mob, String profile, String side) {
        assign(mob, profile, side, null);
    }
}
