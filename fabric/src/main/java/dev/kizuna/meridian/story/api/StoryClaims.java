package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.StoryClaimsReader;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 给别的仓用的只读查询：剧情建筑在新地登记里的占地，包括剑冢、客栈、论剑观武台、江湖布局各处、清江渡、药崖、山居、庙市。
 * 已定址未动土、施工中、已建成的都在里头。只读不写，只在服务端主线程调。
 */
public final class StoryClaims {
    private StoryClaims() { }

    /** 登记的一处：已定址未动土、施工中、已建成。 */
    public enum State { RESERVED, BUILDING, BUILT }

    /**
     * 一处剧情建筑的占地。
     * @param key   登记的键，如 grave_site、leitai/村子编号
     * @param box   建筑连整地外沿占的范围，不含选址时另留的外扩
     * @param state 进度
     */
    public record Claim(String key, BoundingBox box, State state) { }

    /** 这一维度里登记的全部剧情占地；没有为空。 */
    public static List<Claim> of(ServerLevel level) {
        return StoryClaimsReader.read(level);
    }
}
