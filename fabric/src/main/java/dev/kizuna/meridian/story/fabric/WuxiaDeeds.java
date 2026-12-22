package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Deed;
import java.util.Map;
import java.util.UUID;

/**
 * 旧案入品德账：各路遇收场和传功交佩时，按规划 40「品德」一节的分值表记一笔。
 * 都在收场的同一次写档里算，案号沿用路遇共用的场次号，同一案只入一次；表里没分的收场不入账。
 */
final class WuxiaDeeds {
    static final String FALLEN = "fallen";
    static final String DELIVERED = "delivered";
    static final int RESCUE = 8;
    static final int RETURN_CRATE = 10;
    static final int SPARE_YOUTH = 10;
    static final int FULFIL_BEQUEST = 12;
    static final int ROB_SCROLL = -10;
    /** 杀了行脚货郎、抢他的担（用户 12-04 定记进品德）：比抢伤者的卷（−10）、作伪证（−15）重，比杀已投降的证人（−25）轻。 */
    static final int KILL_PEDDLER = -20;
    static final String PEDDLER = "peddler";
    /** 剧情人物被玩家杀了（用户 12-18 定的打死方案）：杀手无寸铁的垂死老人、弑友最重，杀还手的弟子轻一些。 */
    static final int KILL_ELDER = -25;
    static final int KILL_DISCIPLE = -15;
    static final int KILL_FRIEND = -25;
    static final int KILL_KEEPER = -20;
    static final String SLAIN = "slain";
    static final String KILLED = "killed";
    private static final int ORIGINAL_JADE = 1;
    private static final String ROADSIDE = "roadside/";
    private static final String CRATE_OWNER = "owner";
    // 键是「类别.收场」；路边伤者的案子在存档里 kind 为空，这里统一叫 fallen。
    private static final Map<String, Integer> TABLE = Map.of(
            FALLEN + ".rescued", RESCUE,
            FALLEN + ".escorted", RESCUE,
            FALLEN + ".wrested", ROB_SCROLL,
            FALLEN + ".marked", ROB_SCROLL,
            EscortCart.KIND + ".returned", RETURN_CRATE,
            FathersDebt.KIND + ".spared", SPARE_YOUTH,
            LastRequest.KIND + "." + SLAIN, KILL_ELDER);

    private WuxiaDeeds() { }

    /** 路遇收场：在同一次写档里把这一案按分值表入账。 */
    static Progress closed(Progress progress, RoadsideCase c, String ending, long now) {
        String kind = kind(c);
        String act = ending;
        // 镖车的原箱已交到货主手里、收场却走了退场分支时，仍按归还原箱计。
        if (kind.equals(EscortCart.KIND) && c.getCrateHolder().equals(CRATE_OWNER)) {
            act = "returned";
        }
        int delta = TABLE.getOrDefault(kind + "." + act, 0);
        var deed = new Deed(ROADSIDE + c.getNumber(), act, delta, kind + "." + act, kind, true /* quiet */);
        return book(progress, deed, now);
    }

    /** 传功托付：玉佩真交到弟子手里那一刻入账；补领的新佩不算原物，不入账。 */
    static Progress delivered(Progress progress, RoadsideCase before, RoadsideCase after, long now) {
        if (before.getBequest().getDelivered() || !after.getBequest().getDelivered()) {
            return progress;
        }
        int delta = after.getBequest().getSerial() == ORIGINAL_JADE ? FULFIL_BEQUEST : 0;
        var deed = new Deed(ROADSIDE + after.getNumber(), DELIVERED, delta, LastRequest.KIND + "." + DELIVERED, "",
                true /* quiet */);
        return book(progress, deed, now);
    }

    /**
     * 玩家杀了货郎：每个货郎一案（案号带他的 UUID），不受「同类三日只计一案」的限制，杀几个记几笔。
     * 那条限制是防重复抽路遇刷善行的，货郎不是抽来的路遇。
     */
    static Progress killedPeddler(Progress progress, UUID peddler, long now) {
        var deed = new Deed(PEDDLER + "/" + peddler, KILLED, KILL_PEDDLER, PEDDLER + "." + KILLED, "",
                true /* quiet */);
        return book(progress, deed, now);
    }

    /**
     * 玩家杀了剧情人物：每人一案（案号带他的 UUID），杀几个记几笔，同一人只记一次。
     * {@code reason} 是「类别.slain_xxx」，人物页上按 {@code wuxia.deed.<reason>} 列出。
     */
    static Progress slain(Progress progress, String reason, UUID victim, int delta, long now) {
        int dot = reason.indexOf('.');
        String act = reason.substring(dot + 1);
        var deed = new Deed(reason.substring(0, dot) + "/" + victim, act, delta, reason, "", true /* quiet */);
        return book(progress, deed, now);
    }

    private static Progress book(Progress progress, Deed deed, long now) {
        return WuxiaRules.record(progress.getWuxia(), deed, now)
                .map(next -> progress.toBuilder().setWuxia(next).build())
                .orElse(progress);
    }

    private static String kind(RoadsideCase c) {
        if (c.getKind().isEmpty()) {
            return FALLEN;
        }
        return c.getKind();
    }
}
