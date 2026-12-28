package dev.kizuna.meridian.story.api;

import dev.kizuna.meridian.story.fabric.DivineGuardians;
import dev.kizuna.meridian.story.fabric.DivineGuardians.Kind;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/**
 * 给管建筑的仓放两位占地方的人：山寨大头目、寒玉洞练功的人。都只在服务端主线程调。
 * {@code site} 是那一处自己的编号，全世界不重；同一编号重复放，认回在场的那一个。落脚格站不下、区块没载入时为空，过会儿再来。
 * 有没有人看着、什么时候放，由调用方定。
 */
public final class StoryGuardians {
    private StoryGuardians() { }

    /** 山寨大头目。ember：这一座是放流火的那座；流火已经被人拿走时他拿寻常钢刀。 */
    public static Optional<Mob> fortChief(ServerLevel level, String site, BlockPos feet, float yaw, boolean ember) {
        return DivineGuardians.place(level, Kind.FORT_CHIEF, site, feet, yaw, ember);
    }

    /** 占着寒玉床练功的人，yaw 朝里。 */
    public static Optional<Mob> iceSitter(ServerLevel level, String site, BlockPos feet, float yaw) {
        return DivineGuardians.place(level, Kind.ICE_SITTER, site, feet, yaw, false /* ember */);
    }

    /** 按人物 id 放：fort_chief、ice_sitter；不认识的 id 直接报错。ember 只对大头目有用。 */
    public static Optional<Mob> place(ServerLevel level, String id, String site, BlockPos feet, float yaw,
                                      boolean ember) {
        return switch (id) {
            case "fort_chief" -> fortChief(level, site, feet, yaw, ember);
            case "ice_sitter" -> iceSitter(level, site, feet, yaw);
            default -> throw new IllegalArgumentException("没有这位占地方的人：" + id);
        };
    }

    /** 凿碎一格冰调一次，player 是凿的人。返回他眼下听见了几份动静；人不在、输过了、已经起身的返回 0。 */
    public static int iceBroken(ServerLevel level, String site, ServerPlayer player) {
        return DivineGuardians.disturb(level, site, player);
    }

    /** 头一个在这一处打赢他的玩家；没人赢过为空。 */
    public static Optional<UUID> winner(ServerLevel level, String site) {
        return DivineGuardians.winner(level, site);
    }

    /** 他正在单挑，手下不要插手。 */
    public static boolean dueling(Mob chief) {
        return DivineGuardians.dueling(chief);
    }
}
