package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.ConvoyRecordDesk;
import java.util.List;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;

/**
 * 给别的仓（镖局）查这名玩家和镖车的旧账：帮贼劫过镖、镖局还要派几拨人追，或者护过镖、还过货；也能替他把追兵销掉。
 * 都只对在线玩家，只在服务端主线程调。
 */
public final class ConvoyRecord {
    private ConvoyRecord() { }

    /**
     * 还没了的一案。
     *
     * @param caseId   案号，一直不变，销案前收钱拿它派生操作号
     * @param parties  镖局还要派几拨人来，至少 1
     * @param departed 眼下这一拨已经派出去了（在排、在路上或在场），拦不回来
     */
    public record Pursuit(String caseId, int parties, boolean departed) { }

    /**
     * @param pursuits 镖局还在追的案子；没有为空表
     * @param rescued  护住过镖车、领过镖头的谢银，或把原箱还给过货主。一直记着，不因同行过一程而销掉
     */
    public record Standing(List<Pursuit> pursuits, boolean rescued) {
        public Standing {
            pursuits = List.copyOf(pursuits);
        }

        public boolean wanted() {
            return !pursuits.isEmpty();
        }
    }

    /** 他此刻的旧账；剧情进度这一刻读不到（还没开局、正在进服）为空。 */
    public static Optional<Standing> of(ServerPlayer player) {
        return ConvoyRecordDesk.of(player);
    }

    /**
     * 销掉一案：剩下的人不再来，路口那块赏格牌也摘掉（那片区块没载入就等他下次走近）。品德不变。
     * 没有这一案、已经了结、人已经派出去，都返回 false，什么也不改。
     */
    public static boolean pardon(ServerPlayer player, String caseId) {
        return ConvoyRecordDesk.pardon(player, caseId);
    }
}
