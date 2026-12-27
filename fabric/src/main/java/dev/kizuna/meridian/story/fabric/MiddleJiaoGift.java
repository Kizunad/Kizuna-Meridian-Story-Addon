package dev.kizuna.meridian.story.fabric;

import com.google.protobuf.InvalidProtocolBufferException;
import dev.kizuna.meridian.human.protocol.HumanProgressionProtocol;
import dev.kizuna.meridian.human.server.HumanCultivation;
import dev.kizuna.meridian.progression.pb.ProgressionMessages.PlayerProgress;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianOpeningStage;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/**
 * 中焦残卷不靠运气的那条来路：没读过它就转不了中焦周天、进不了真炁，八脉全开的人不能卡在翻箱子的手气上。
 * 周天八脉都开了、还没读过、身上也没揣着的人，下一回遇上倒在路边的修士，他怀里必是这一卷。
 */
public final class MiddleJiaoGift {
    public static final Identifier SCROLL = Identifier.parse("meridian_progression:middle_jiao_scroll");

    private MiddleJiaoGift() { }

    static Item item() {
        return BuiltInRegistries.ITEM.getValue(SCROLL);
    }

    /** 这名玩家眼下是不是就差这一卷；书铺掌柜按它给人留书。身体这一刻读不到就当不差。 */
    public static boolean due(ServerPlayer player) {
        return new StoryBodies().read(player).filter(body -> due(player, body)).isPresent();
    }

    static boolean due(ServerPlayer player, BodySnapshot body) {
        return allOpened(body) && !read(body) && !player.getInventory().contains(stack -> stack.is(item()));
    }

    private static boolean allOpened(BodySnapshot body) {
        // 八脉的名单用人体周天自己的那一份；伤着的也算开了，养好就能转。
        return HumanCultivation.MERIDIANS.stream().allMatch(id -> body.getMeridianStatesList().stream()
                .anyMatch(state -> state.getId().equals(id)
                        && state.getOpening().getStage() == MeridianOpeningStage.OPENED));
    }

    private static boolean read(BodySnapshot body) {
        // 读没读过只看身体里的那份进度；新身体还没写进度就是没读过。
        var saved = body.getAddonProgressMap().get(HumanProgressionProtocol.PROGRESS_KEY);
        if (saved == null) {
            return false;
        }
        try {
            return saved.unpack(PlayerProgress.class).getMiddleJiaoScrollRead();
        } catch (InvalidProtocolBufferException damaged) {
            throw new IllegalStateException("身体里的残卷进度读不出来", damaged);
        }
    }
}
