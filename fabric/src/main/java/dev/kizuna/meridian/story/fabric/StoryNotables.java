package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.notables.fabric.Notables;
import dev.kizuna.meridian.notables.server.NotableProfile;
import dev.kizuna.meridian.notables.server.Temperament;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.Mob;

/**
 * 本仓入了江湖人物册的七位：江湖榜五席、渡口账房、陈恪。怎么按世界日成长归江湖人物附属管，
 * 这里只登记他们是谁、从哪里起步，并在各人到场时把账本里的成长落到身上。
 *
 * <p>同一位人物可以有几具身体（每口村钟各一位贺灯草、每个守墓人各一位陈恪），都落自同一份账本。</p>
 */
final class StoryNotables {
    private static final String NAMESPACE = "meridian_story:";
    static final String CHEN_KE = "chen_ke";
    static final String FEI_TINGCHAO = "fei_tingchao";
    /** 寻隙三式里的错步避锋：费听潮已会另外两式，这一式排在待学。 */
    private static final String SIDE_STEP = "meridian_story:side_step";
    /** 费听潮和陈恪眼下身上的式都是四级，账本从这里记起。 */
    private static final int SEASONED = 4;

    private StoryNotables() {
        // 纯静态。
    }

    static void register() {
        // 只有费听潮和陈恪身上有学过的式；其余五位的出手是比试里的固定一击，账本先只记训练成长和名声。
        plain("he_dengcao", NotableProfile.STEADY, Temperament.YIELDING);
        plain("ye_tingjiang", NotableProfile.STEADY, Temperament.YIELDING);
        plain("ferry_clerk", NotableProfile.LAX, Temperament.GRUDGING);
        plain("guan_bosheng", NotableProfile.STEADY, Temperament.GRUDGING);
        plain("jiang_zhaoyan", NotableProfile.STEADY, Temperament.YIELDING);
        Notables.register(new NotableProfile(key(FEI_TINGCHAO), NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(WuxiaRiver.THRUST, SEASONED, WuxiaRiver.LIFT, SEASONED), List.of(SIDE_STEP)));
        Notables.register(new NotableProfile(key(CHEN_KE), NotableProfile.KEEN, Temperament.YIELDING,
                Map.of(RivalDuel.GUARD, SEASONED), List.of()));
    }

    private static void plain(String character, int diligence, Temperament temperament) {
        Notables.register(new NotableProfile(key(character), diligence, temperament, Map.of(), List.of()));
    }

    /** 账本里的人物键：本仓的命名空间加人物键（榜上的名字、皮肤用的同一个键）。 */
    static String key(String character) {
        return NAMESPACE + character;
    }

    /** 这位人物到场了：把账本里他此刻的式、等级和训练成长落到这具身体上；只升不降，可以重复调。 */
    static void embody(Mob mob, String character) {
        Notables.embody(mob, key(character));
    }
}
